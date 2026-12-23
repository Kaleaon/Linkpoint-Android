package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.UploadQuoteExpiredException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class AssetUploadBulkQueueTest {

    private fun sampleQuote(
        name: String,
        assetType: String = "texture",
        uploadPrice: Int = 10,
        folderId: UUID = UUID.randomUUID(),
        uploaderUrl: String = "https://sim.example.test/upload/${UUID.randomUUID()}",
    ): AssetUploadQuote = AssetUploadQuote(
        assetType = assetType,
        inventoryType = if (assetType == "texture") "texture" else assetType,
        assetTypeCode = 0,
        invTypeCode = 0,
        folderId = folderId,
        name = name,
        description = "Bulk upload",
        nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
        uploaderUrl = uploaderUrl,
        uploadPrice = uploadPrice,
    )

    private fun sampleItem(
        id: Int,
        fileName: String = "item_$id.png",
        assetName: String = "item_$id",
        kind: UploadAssetKind? = UploadAssetKind.IMAGE,
        status: BulkUploadItemStatus = BulkUploadItemStatus.READY,
        payloadBytes: ByteArray? = byteArrayOf(1, 2, 3, 4),
        quote: AssetUploadQuote? = null,
        skipReason: String? = null,
    ): BulkUploadItem = BulkUploadItem(
        id = id,
        sourceUri = "content://test/$fileName",
        fileName = fileName,
        assetName = assetName,
        kind = kind,
        status = status,
        payloadBytes = payloadBytes,
        quote = quote,
        skipReason = skipReason,
    )

    @Test
    fun detectKindOrNullIdentifiesSupportedFormatsAndRejectsUnsupported() {
        assertEquals(
            UploadAssetKind.IMAGE,
            AssetUploadLogic.detectKindOrNull("brick_wall.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)),
        )
        assertEquals(
            UploadAssetKind.IMAGE,
            AssetUploadLogic.detectKindOrNull("albedo.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())),
        )
        assertEquals(
            UploadAssetKind.SOUND,
            AssetUploadLogic.detectKindOrNull("door_click.wav", "RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray()),
        )
        assertEquals(
            UploadAssetKind.SOUND,
            AssetUploadLogic.detectKindOrNull("ambient.ogg", "OggS\u0000\u0002".toByteArray()),
        )
        assertEquals(
            UploadAssetKind.ANIMATION,
            AssetUploadLogic.detectKindOrNull("idle_stance.bvh", "HIERARCHY\nROOT Hips".toByteArray()),
        )
        assertEquals(
            UploadAssetKind.ANIMATION,
            AssetUploadLogic.detectKindOrNull("wave.anim", byteArrayOf(1, 0, 0, 0)),
        )
        assertEquals(
            UploadAssetKind.MATERIAL,
            AssetUploadLogic.detectKindOrNull(
                "oak_pbr.gltf",
                """{"materials":[{"pbrMetallicRoughness":{}}]}""".toByteArray(),
            ),
        )
        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKindOrNull("welcome.txt", "Welcome to our sim!".toByteArray()),
        )
        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKindOrNull("door.lsl", "default { state_entry() {} }".toByteArray()),
        )
        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKindOrNull("helper.luau", "local x = 1".toByteArray()),
        )
        assertEquals(
            UploadAssetKind.MESH,
            AssetUploadLogic.detectKindOrNull("chair.dae", "<COLLADA></COLLADA>".toByteArray()),
        )
        assertEquals(
            UploadAssetKind.MESH,
            AssetUploadLogic.detectKindOrNull("model.glb", byteArrayOf(0x67, 0x6C, 0x54, 0x46)),
        )

        // Unsupported formats return null so the bulk queue marks them as skipped instead of misclassifying
        assertNull(AssetUploadLogic.detectKindOrNull("raw_model.psd", byteArrayOf(0x38, 0x42, 0x50, 0x53)))
        assertNull(AssetUploadLogic.detectKindOrNull("archive.zip", byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertNull(AssetUploadLogic.detectKindOrNull("config.json", """{"foo":"bar"}""".toByteArray()))
    }

    @Test
    fun summarizeBulkQueueAndBalanceValidationEnforceCombinedFeeRules() {
        val items = listOf(
            sampleItem(
                id = 1,
                fileName = "brick.png",
                kind = UploadAssetKind.IMAGE,
                status = BulkUploadItemStatus.QUOTED,
                quote = sampleQuote("brick", uploadPrice = 10),
            ),
            sampleItem(
                id = 2,
                fileName = "click.wav",
                kind = UploadAssetKind.SOUND,
                status = BulkUploadItemStatus.QUOTED,
                quote = sampleQuote("click", assetType = "sound", uploadPrice = 10),
            ),
            sampleItem(
                id = 3,
                fileName = "idle.bvh",
                kind = UploadAssetKind.ANIMATION,
                status = BulkUploadItemStatus.QUOTED,
                quote = sampleQuote("idle", assetType = "animation", uploadPrice = 10),
            ),
            sampleItem(
                id = 4,
                fileName = "raw.psd",
                kind = null,
                status = BulkUploadItemStatus.SKIPPED,
                payloadBytes = null,
                skipReason = "Unsupported format (.psd)",
            ),
        )

        val summary = AssetUploadLogic.summarizeBulkQueue(items)
        assertEquals(3, summary.compatibleCount)
        assertEquals(1, summary.skippedCount)
        assertEquals(3, summary.quotedCount)
        assertEquals(30, summary.totalQuotedFeeLinden)
        assertEquals(1, summary.typeCounts[UploadAssetKind.IMAGE])
        assertEquals(1, summary.typeCounts[UploadAssetKind.SOUND])
        assertEquals(1, summary.typeCounts[UploadAssetKind.ANIMATION])

        val breakdown = AssetUploadLogic.formatBulkTypeBreakdown(items)
        assertEquals("1 Image, 1 Sound, 1 Animation", breakdown)

        val quotedState = BatchUploadQuoteState.Quoted(
            itemQuotes = items.mapNotNull { item -> item.quote?.let { item.id to it } }.toMap(),
            totalPriceLinden = 30,
            compatibleCount = 3,
        )
        assertTrue(AssetUploadLogic.isBatchReadyForConfirmation(items, quotedState, balanceLinden = 450))
        assertEquals(420, AssetUploadLogic.remainingBalanceForBatch(balanceLinden = 450, totalFeeLinden = 30))
        assertEquals(0, AssetUploadLogic.balanceShortfallForBatch(balanceLinden = 450, totalFeeLinden = 30))

        // Insufficient balance blocks confirmation and calculates exact shortfall
        assertFalse(AssetUploadLogic.isBatchReadyForConfirmation(items, quotedState, balanceLinden = 20))
        assertEquals(10, AssetUploadLogic.balanceShortfallForBatch(balanceLinden = 20, totalFeeLinden = 30))

        // Unknown balance blocks paid batch confirmation
        assertFalse(AssetUploadLogic.isBatchReadyForConfirmation(items, quotedState, balanceLinden = null))

        // Free L$0 batch (e.g., OpenSim) is allowed even when balance is null
        val freeState = BatchUploadQuoteState.Quoted(
            itemQuotes = mapOf(1 to sampleQuote("brick", uploadPrice = 0)),
            totalPriceLinden = 0,
            compatibleCount = 1,
        )
        assertTrue(AssetUploadLogic.isBatchReadyForConfirmation(listOf(items.first()), freeState, balanceLinden = null))

        // Cancelling confirmation returns cleanly to Quoted without dropping server quotes
        val confirming = BatchUploadQuoteState.Confirming(
            itemQuotes = quotedState.itemQuotes,
            totalPriceLinden = quotedState.totalPriceLinden,
            compatibleCount = quotedState.compatibleCount,
        )
        assertEquals(quotedState, AssetUploadLogic.transitionBatchAfterCancel(confirming))
    }

    @Test
    fun sequentialRunnerUploadsAllCompatibleItemsAndSkipsIncompatible() = runTest {
        val folderId = UUID.randomUUID()
        val items = listOf(
            sampleItem(id = 1, assetName = "brick_wall", kind = UploadAssetKind.IMAGE, status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 2, assetName = "door_click", kind = UploadAssetKind.SOUND, status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 3, assetName = "raw_model", kind = null, status = BulkUploadItemStatus.SKIPPED, payloadBytes = null),
        )
        val initialQuotes = mapOf(
            1 to sampleQuote("brick_wall", uploadPrice = 10, folderId = folderId),
            2 to sampleQuote("door_click", assetType = "sound", uploadPrice = 10, folderId = folderId),
        )
        val uploadedNames = mutableListOf<String>()
        val statusHistory = mutableListOf<Pair<Int, BulkUploadItemStatus>>()

        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = items,
            initialQuotes = initialQuotes,
            requestFreshQuote = { error("Should not re-quote when initial quotes succeed") },
            confirmUpload = { quote, _ ->
                uploadedNames.add(quote.name)
                AssetUploadResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = quote.folderId,
                    uploadPrice = quote.uploadPrice,
                )
            },
            onItemUpdated = { id, status, _, _, _ -> statusHistory.add(id to status) },
        )

        assertEquals(listOf(1, 2), result.succeededItemIds)
        assertTrue(result.failedItemErrors.isEmpty())
        assertEquals(setOf(folderId), result.touchedFolderIds)
        assertEquals(0, result.requotedCount)
        assertEquals(listOf("brick_wall", "door_click"), uploadedNames)
        assertTrue(statusHistory.contains(1 to BulkUploadItemStatus.UPLOADING))
        assertTrue(statusHistory.contains(1 to BulkUploadItemStatus.UPLOADED))
        assertTrue(statusHistory.contains(2 to BulkUploadItemStatus.UPLOADED))
        assertFalse(statusHistory.any { it.first == 3 })
    }

    @Test
    fun sequentialRunnerAutoRequotesOnUploadQuoteExpiredException() = runTest {
        val folderId = UUID.randomUUID()
        val item = sampleItem(id = 1, assetName = "brick_wall", status = BulkUploadItemStatus.QUOTED)
        val staleQuote = sampleQuote("brick_wall", uploaderUrl = "https://sim.example.test/upload/stale", folderId = folderId)
        val freshQuote = sampleQuote("brick_wall", uploaderUrl = "https://sim.example.test/upload/fresh", folderId = folderId)
        val seenUrls = mutableListOf<String>()

        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = listOf(item),
            initialQuotes = mapOf(1 to staleQuote),
            requestFreshQuote = { freshQuote },
            confirmUpload = { quote, _ ->
                seenUrls.add(quote.uploaderUrl)
                if (quote.uploaderUrl == staleQuote.uploaderUrl) {
                    throw IllegalStateException("Wrapped expiry", UploadQuoteExpiredException("One-time URL expired"))
                }
                AssetUploadResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = quote.folderId,
                    uploadPrice = quote.uploadPrice,
                )
            },
        )

        assertEquals(listOf(1), result.succeededItemIds)
        assertTrue(result.failedItemErrors.isEmpty())
        assertEquals(1, result.requotedCount)
        assertEquals(listOf(staleQuote.uploaderUrl, freshQuote.uploaderUrl), seenUrls)
        assertTrue(AssetUploadLogic.isQuoteExpiredError(RuntimeException(UploadQuoteExpiredException("expired"))))
    }

    @Test
    fun sequentialRunnerPreservesCompletedItemsOnPartialFailureAndRetriesFailedOnly() = runTest {
        val folderId = UUID.randomUUID()
        var queue = listOf(
            sampleItem(id = 1, assetName = "first_ok", status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 2, assetName = "second_fail", status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 3, assetName = "third_ok", status = BulkUploadItemStatus.QUOTED),
        )
        val quotes = mapOf(
            1 to sampleQuote("first_ok", folderId = folderId),
            2 to sampleQuote("second_fail", folderId = folderId),
            3 to sampleQuote("third_ok", folderId = folderId),
        )

        val firstPass = BulkUploadRunner.runSequentialBulkUpload(
            items = queue,
            initialQuotes = quotes,
            requestFreshQuote = { sampleQuote(it.assetName, folderId = folderId) },
            confirmUpload = { quote, _ ->
                if (quote.name == "second_fail") {
                    throw IllegalStateException("Simulator busy")
                }
                AssetUploadResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = quote.folderId,
                    uploadPrice = quote.uploadPrice,
                )
            },
            onItemUpdated = { id, status, quote, assetId, err ->
                queue = queue.map { item ->
                    if (item.id == id) {
                        item.copy(status = status, quote = quote ?: item.quote, uploadedAssetId = assetId ?: item.uploadedAssetId, errorMessage = err)
                    } else {
                        item
                    }
                }
            },
        )

        assertEquals(listOf(1, 3), firstPass.succeededItemIds)
        assertEquals(mapOf(2 to "Simulator busy"), firstPass.failedItemErrors)
        assertEquals(BulkUploadItemStatus.UPLOADED, queue.first { it.id == 1 }.status)
        assertEquals(BulkUploadItemStatus.FAILED, queue.first { it.id == 2 }.status)
        assertEquals(BulkUploadItemStatus.UPLOADED, queue.first { it.id == 3 }.status)

        // Retry only failed items — completed items 1 and 3 must NOT be uploaded a second time
        val retriedNames = mutableListOf<String>()
        val retryItems = queue.filter { it.status == BulkUploadItemStatus.FAILED }
            .map { it.copy(status = BulkUploadItemStatus.QUOTED, errorMessage = null) }
        val retryPass = BulkUploadRunner.runSequentialBulkUpload(
            items = retryItems,
            initialQuotes = mapOf(2 to sampleQuote("second_fail", folderId = folderId)),
            requestFreshQuote = { sampleQuote(it.assetName, folderId = folderId) },
            confirmUpload = { quote, _ ->
                retriedNames.add(quote.name)
                AssetUploadResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = quote.folderId,
                    uploadPrice = quote.uploadPrice,
                )
            },
        )

        assertEquals(listOf(2), retryPass.succeededItemIds)
        assertEquals(listOf("second_fail"), retriedNames)
    }

    @Test
    fun spoolerEnforcesTierBudgetFreeSpaceReserveAndProtectsActiveDirs() {
        val cacheDir = Files.createTempDirectory("bulk_spool_test").toFile()
        try {
            val staleDir = File(File(cacheDir, BulkUploadSpooler.SPOOL_DIR_NAME), "spool_stale_1")
            val _ = staleDir.mkdirs()
            val staleFile = File(staleDir, "item_99.bin").apply { writeBytes(byteArrayOf(9, 9, 9)) }

            val sessionDir = BulkUploadSpooler.createSessionDir(cacheDir)
            val firstPayload = ByteArray(16) { it.toByte() }
            val firstWrite = BulkUploadSpooler.writePayload(
                spoolDir = sessionDir,
                itemId = 1,
                payloadBytes = firstPayload,
                currentSpooledBytes = 0L,
                maxSpoolBytes = 24L,
                minFreeSpaceBytes = 1024L,
                usableSpaceProvider = { 4096L },
            )
            assertTrue(firstWrite is BulkSpoolWriteResult.Written)
            val written = firstWrite as BulkSpoolWriteResult.Written
            assertEquals(16L, written.byteSize)
            assertArrayEquals(firstPayload, BulkUploadSpooler.readPayload(written.file.absolutePath))

            // Exceeding cumulative budget returns BudgetExceeded without writing another file
            val budgetResult = BulkUploadSpooler.writePayload(
                spoolDir = sessionDir,
                itemId = 2,
                payloadBytes = ByteArray(16) { 1 },
                currentSpooledBytes = written.byteSize,
                maxSpoolBytes = 24L,
                minFreeSpaceBytes = 1024L,
                usableSpaceProvider = { 4096L },
            )
            assertTrue(budgetResult is BulkSpoolWriteResult.BudgetExceeded)
            assertFalse(File(sessionDir, "item_2.bin").exists())

            // Dropping below minimum free-space reserve returns LowFreeSpace
            val lowSpaceResult = BulkUploadSpooler.writePayload(
                spoolDir = sessionDir,
                itemId = 3,
                payloadBytes = ByteArray(4) { 2 },
                currentSpooledBytes = written.byteSize,
                maxSpoolBytes = DeviceTierDefaults.CONSTRAINED_BULK_UPLOAD_MAX_SPOOL_BYTES,
                minFreeSpaceBytes = 1024L,
                usableSpaceProvider = { 512L },
            )
            assertTrue(lowSpaceResult is BulkSpoolWriteResult.LowFreeSpace)

            // Stale sweep removes staleDir but preserves active sessionDir
            val deletedStale = BulkUploadSpooler.cleanupStaleDirs(cacheDir, keepDirPath = sessionDir.absolutePath)
            assertEquals(1, deletedStale)
            assertFalse(staleFile.exists())
            assertFalse(staleDir.exists())
            assertTrue(written.file.exists())

            // Deleting single payload file and session dir cleans everything up
            assertTrue(BulkUploadSpooler.deletePayloadFile(written.file.absolutePath))
            assertNull(BulkUploadSpooler.readPayload(written.file.absolutePath))
            assertTrue(BulkUploadSpooler.deleteSessionDir(sessionDir.absolutePath))
            assertFalse(sessionDir.exists())
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun sequentialRunnerStreamsSpooledPayloadsOneAtATimeRetriesExpiredQuotesAndHandlesMissingSpool() = runTest {
        val cacheDir = Files.createTempDirectory("bulk_runner_spool_test").toFile()
        try {
            val sessionDir = BulkUploadSpooler.createSessionDir(cacheDir)
            val payload1 = byteArrayOf(10, 20, 30, 40)
            val payload3 = byteArrayOf(50, 60, 70)
            val file1 = (
                BulkUploadSpooler.writePayload(
                    spoolDir = sessionDir,
                    itemId = 1,
                    payloadBytes = payload1,
                    currentSpooledBytes = 0L,
                    minFreeSpaceBytes = 0L,
                ) as BulkSpoolWriteResult.Written
                ).file
            val file3 = (
                BulkUploadSpooler.writePayload(
                    spoolDir = sessionDir,
                    itemId = 3,
                    payloadBytes = payload3,
                    currentSpooledBytes = payload1.size.toLong(),
                    minFreeSpaceBytes = 0L,
                ) as BulkSpoolWriteResult.Written
                ).file
            val missingPath = File(sessionDir, "item_2_missing.bin").absolutePath

            val items = listOf(
                BulkUploadItem(
                    id = 1,
                    sourceUri = "content://test/one.png",
                    spooledPayloadPath = file1.absolutePath,
                    encodedByteSize = payload1.size.toLong(),
                    fileName = "one.png",
                    assetName = "one",
                    kind = UploadAssetKind.IMAGE,
                    status = BulkUploadItemStatus.QUOTED,
                    payloadBytes = null,
                ),
                BulkUploadItem(
                    id = 2,
                    sourceUri = "content://test/two.png",
                    spooledPayloadPath = missingPath,
                    encodedByteSize = 128L,
                    fileName = "two.png",
                    assetName = "two",
                    kind = UploadAssetKind.IMAGE,
                    status = BulkUploadItemStatus.QUOTED,
                    payloadBytes = null,
                ),
                BulkUploadItem(
                    id = 3,
                    sourceUri = "content://test/three.ogg",
                    spooledPayloadPath = file3.absolutePath,
                    encodedByteSize = payload3.size.toLong(),
                    fileName = "three.ogg",
                    assetName = "three",
                    kind = UploadAssetKind.SOUND,
                    status = BulkUploadItemStatus.QUOTED,
                    payloadBytes = null,
                ),
            )
            assertTrue(items.all { it.payloadBytes == null && it.isUploadableNow })

            val folderId = UUID.randomUUID()
            val staleQuote3 = sampleQuote("three", assetType = "sound", uploaderUrl = "https://sim.example.test/stale3", folderId = folderId)
            val freshQuote3 = sampleQuote("three", assetType = "sound", uploaderUrl = "https://sim.example.test/fresh3", folderId = folderId)
            val loadedIds = mutableListOf<Int>()
            val uploadedPayloads = linkedMapOf<String, ByteArray>()

            val result = BulkUploadRunner.runSequentialBulkUpload(
                items = items,
                initialQuotes = mapOf(
                    1 to sampleQuote("one", folderId = folderId),
                    2 to sampleQuote("two", folderId = folderId),
                    3 to staleQuote3,
                ),
                requestFreshQuote = { item ->
                    assertEquals(3, item.id)
                    freshQuote3
                },
                loadPayload = { item ->
                    loadedIds.add(item.id)
                    item.spooledPayloadPath?.let(BulkUploadSpooler::readPayload)
                },
                confirmUpload = { quote, bytes ->
                    if (quote.uploaderUrl == staleQuote3.uploaderUrl) {
                        throw UploadQuoteExpiredException("Expired one-time URL")
                    }
                    uploadedPayloads[quote.name] = bytes
                    AssetUploadResult(
                        assetId = UUID.randomUUID(),
                        inventoryItemId = UUID.randomUUID(),
                        folderId = quote.folderId,
                        uploadPrice = quote.uploadPrice,
                    )
                },
                onItemUploaded = { uploadedItem, _ ->
                    val _ = BulkUploadSpooler.deletePayloadFile(uploadedItem.spooledPayloadPath)
                },
                missingPayloadMessage = "Spool file missing",
            )

            assertEquals(listOf(1, 2, 3), loadedIds)
            assertEquals(listOf(1, 3), result.succeededItemIds)
            assertEquals(mapOf(2 to "Spool file missing"), result.failedItemErrors)
            assertEquals(1, result.requotedCount)
            assertNotNull(uploadedPayloads["one"])
            assertArrayEquals(payload1, uploadedPayloads["one"])
            assertArrayEquals(payload3, uploadedPayloads["three"])
            assertFalse("Uploaded spool file 1 must be deleted", file1.exists())
            assertFalse("Uploaded spool file 3 must be deleted", file3.exists())
            val _ = BulkUploadSpooler.deleteSessionDir(sessionDir.absolutePath)
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }
}

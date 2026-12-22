package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.UploadQuoteExpiredException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
}

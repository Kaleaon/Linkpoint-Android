package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.UploadQuoteExpiredException
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class AssetUploadBulkQueueTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun sequentialRunnerFailsUnquotedItemsWithoutRequestingQuoteOrConfirming() = runTest {
        val item = sampleItem(id = 1, assetName = "unquoted_asset", status = BulkUploadItemStatus.READY, quote = null)
        var freshQuoteCalls = 0
        var confirmCalls = 0
        val statuses = mutableListOf<Pair<BulkUploadItemStatus, String?>>()

        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = listOf(item),
            initialQuotes = emptyMap(),
            requestFreshQuote = {
                freshQuoteCalls++
                sampleQuote(it.assetName)
            },
            confirmUpload = { _, _ ->
                confirmCalls++
                error("confirmUpload must not be called for unquoted items")
            },
            onItemUpdated = { _, status, _, _, err -> val _ = statuses.add(status to err) },
            missingQuoteMessage = "Missing quote",
        )

        assertTrue(result.succeededItemIds.isEmpty())
        assertEquals(mapOf(1 to "Missing quote"), result.failedItemErrors)
        assertEquals(0, freshQuoteCalls)
        assertEquals(0, confirmCalls)
        assertEquals(0, result.requotedCount)
        assertEquals(BulkUploadItemStatus.FAILED to "Missing quote", statuses.last())
    }

    @Test
    fun sequentialRunnerAbortsExpiredRequoteWhenFeeIncreasesOrIsNegative() = runTest {
        val folderId = UUID.randomUUID()
        val item1 = sampleItem(id = 1, assetName = "price_up", status = BulkUploadItemStatus.QUOTED)
        val item2 = sampleItem(id = 2, assetName = "price_negative", status = BulkUploadItemStatus.QUOTED)
        val stale1 = sampleQuote("price_up", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/1", folderId = folderId)
        val higher1 = sampleQuote("price_up", uploadPrice = 20, uploaderUrl = "https://sim.example.test/fresh/1", folderId = folderId)
        val stale2 = sampleQuote("price_negative", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/2", folderId = folderId)
        val negative2 = sampleQuote("price_negative", uploadPrice = -5, uploaderUrl = "https://sim.example.test/fresh/2", folderId = folderId)
        val confirmedUrls = mutableListOf<String>()
        val finalQuotes = mutableMapOf<Int, AssetUploadQuote?>()

        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = listOf(item1, item2),
            initialQuotes = mapOf(1 to stale1, 2 to stale2),
            requestFreshQuote = { item -> if (item.id == 1) higher1 else negative2 },
            confirmUpload = { quote, _ ->
                val _ = confirmedUrls.add(quote.uploaderUrl)
                throw UploadQuoteExpiredException("One-time URL expired")
            },
            onItemUpdated = { id, status, quote, _, _ ->
                if (status == BulkUploadItemStatus.FAILED) {
                    finalQuotes[id] = quote
                }
            },
            currentBalanceProvider = { 1000 },
            feeIncreasedMessage = "Fee changed",
        )

        assertTrue(result.succeededItemIds.isEmpty())
        assertEquals(mapOf(1 to "Fee changed", 2 to "Fee changed"), result.failedItemErrors)
        assertEquals(2, result.requotedCount)
        assertEquals(listOf(stale1.uploaderUrl, stale2.uploaderUrl), confirmedUrls)
        assertEquals(stale1, finalQuotes[1])
        assertEquals(stale2, finalQuotes[2])
    }

    @Test
    fun sequentialRunnerAbortsExpiredRequoteWhenBalanceIsInsufficientOrUnavailable() = runTest {
        val folderId = UUID.randomUUID()
        val itemInsufficient = sampleItem(id = 1, assetName = "low_bal", status = BulkUploadItemStatus.QUOTED)
        val itemUnavailable = sampleItem(id = 2, assetName = "null_bal", status = BulkUploadItemStatus.QUOTED)
        val stale1 = sampleQuote("low_bal", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/low", folderId = folderId)
        val fresh1 = sampleQuote("low_bal", uploadPrice = 10, uploaderUrl = "https://sim.example.test/fresh/low", folderId = folderId)
        val stale2 = sampleQuote("null_bal", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/null", folderId = folderId)
        val fresh2 = sampleQuote("null_bal", uploadPrice = 10, uploaderUrl = "https://sim.example.test/fresh/null", folderId = folderId)
        val confirmedUrls = mutableListOf<String>()
        var currentBalance: Int? = 5

        val insufficientResult = BulkUploadRunner.runSequentialBulkUpload(
            items = listOf(itemInsufficient),
            initialQuotes = mapOf(1 to stale1),
            requestFreshQuote = { fresh1 },
            confirmUpload = { quote, _ ->
                val _ = confirmedUrls.add(quote.uploaderUrl)
                throw UploadQuoteExpiredException("Expired")
            },
            currentBalanceProvider = { currentBalance },
            insufficientBalanceMessage = "Insufficient L$",
        )

        assertTrue(insufficientResult.succeededItemIds.isEmpty())
        assertEquals(mapOf(1 to "Insufficient L$"), insufficientResult.failedItemErrors)
        assertEquals(1, insufficientResult.requotedCount)
        assertEquals(listOf(stale1.uploaderUrl), confirmedUrls)

        confirmedUrls.clear()
        currentBalance = null
        val unavailableResult = BulkUploadRunner.runSequentialBulkUpload(
            items = listOf(itemUnavailable),
            initialQuotes = mapOf(2 to stale2),
            requestFreshQuote = { fresh2 },
            confirmUpload = { quote, _ ->
                val _ = confirmedUrls.add(quote.uploaderUrl)
                throw UploadQuoteExpiredException("Expired")
            },
            currentBalanceProvider = { currentBalance },
            insufficientBalanceMessage = "Insufficient L$",
        )

        assertTrue(unavailableResult.succeededItemIds.isEmpty())
        assertEquals(mapOf(2 to "Insufficient L$"), unavailableResult.failedItemErrors)
        assertEquals(1, unavailableResult.requotedCount)
        assertEquals(listOf(stale2.uploaderUrl), confirmedUrls)
    }

    @Test
    fun sequentialRunnerAllowsEqualLowerAndFreeRequotesWithBalanceChecks() = runTest {
        val folderId = UUID.randomUUID()
        val items = listOf(
            sampleItem(id = 1, assetName = "equal_fee", status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 2, assetName = "lower_fee", status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 3, assetName = "free_fee", status = BulkUploadItemStatus.QUOTED),
        )
        val staleQuotes = mapOf(
            1 to sampleQuote("equal_fee", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/1", folderId = folderId),
            2 to sampleQuote("lower_fee", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/2", folderId = folderId),
            3 to sampleQuote("free_fee", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/3", folderId = folderId),
        )
        val freshQuotes = mapOf(
            1 to sampleQuote("equal_fee", uploadPrice = 10, uploaderUrl = "https://sim.example.test/fresh/1", folderId = folderId),
            2 to sampleQuote("lower_fee", uploadPrice = 5, uploaderUrl = "https://sim.example.test/fresh/2", folderId = folderId),
            3 to sampleQuote("free_fee", uploadPrice = 0, uploaderUrl = "https://sim.example.test/fresh/3", folderId = folderId),
        )
        val balances = ArrayDeque(listOf<Int?>(10, 5, null))

        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = items,
            initialQuotes = staleQuotes,
            requestFreshQuote = { item -> freshQuotes.getValue(item.id) },
            confirmUpload = { quote, _ ->
                if (quote.uploaderUrl.contains("/stale/")) {
                    throw UploadQuoteExpiredException("Expired")
                }
                AssetUploadResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = quote.folderId,
                    uploadPrice = quote.uploadPrice,
                )
            },
            currentBalanceProvider = { balances.removeFirst() },
        )

        assertEquals(listOf(1, 2, 3), result.succeededItemIds)
        assertTrue(result.failedItemErrors.isEmpty())
        assertEquals(3, result.requotedCount)
    }

    @Test
    fun parallelRunnerIsolatesRequoteGuardRejectionsAndCompletesApprovedSiblings() = runTest {
        val folderId = UUID.randomUUID()
        val items = listOf(
            sampleItem(id = 1, assetName = "ok_one", status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 2, assetName = "fee_jump", status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 3, assetName = "low_bal", status = BulkUploadItemStatus.QUOTED),
            sampleItem(id = 4, assetName = "ok_two", status = BulkUploadItemStatus.QUOTED),
        )
        val initialQuotes = mapOf(
            1 to sampleQuote("ok_one", uploadPrice = 10, uploaderUrl = "https://sim.example.test/ok/1", folderId = folderId),
            2 to sampleQuote("fee_jump", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/2", folderId = folderId),
            3 to sampleQuote("low_bal", uploadPrice = 10, uploaderUrl = "https://sim.example.test/stale/3", folderId = folderId),
            4 to sampleQuote("ok_two", uploadPrice = 10, uploaderUrl = "https://sim.example.test/ok/4", folderId = folderId),
        )

        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = items,
            initialQuotes = initialQuotes,
            maxConcurrency = 4,
            requestFreshQuote = { item ->
                when (item.id) {
                    2 -> sampleQuote("fee_jump", uploadPrice = 25, uploaderUrl = "https://sim.example.test/fresh/2", folderId = folderId)
                    3 -> sampleQuote("low_bal", uploadPrice = 10, uploaderUrl = "https://sim.example.test/fresh/3", folderId = folderId)
                    else -> error("Unexpected requote for ${item.id}")
                }
            },
            confirmUpload = { quote, _ ->
                delay(10L)
                if (quote.uploaderUrl.contains("/stale/")) {
                    throw UploadQuoteExpiredException("Expired")
                }
                AssetUploadResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = quote.folderId,
                    uploadPrice = quote.uploadPrice,
                )
            },
            currentBalanceProvider = { 5 },
            feeIncreasedMessage = "Fee increased",
            insufficientBalanceMessage = "Balance too low",
        )

        assertEquals(listOf(1, 4), result.succeededItemIds)
        assertEquals(mapOf(2 to "Fee increased", 3 to "Balance too low"), result.failedItemErrors)
        assertEquals(2, result.requotedCount)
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
            failureMessage = { "Localized upload failure" },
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
        assertEquals(mapOf(2 to "Localized upload failure"), firstPass.failedItemErrors)
        assertEquals("Localized upload failure", queue.first { it.id == 2 }.errorMessage)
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

    @Test
    fun bulkUploadConcurrencyForTierMatchesStandardAndConstrainedBounds() {
        assertEquals(2, bulkUploadConcurrencyForTier(DeviceTier.CONSTRAINED))
        assertEquals(4, bulkUploadConcurrencyForTier(DeviceTier.STANDARD))
        assertEquals(4, bulkUploadConcurrencyForTier(DeviceTier.HIGH_END))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun fetchBatchQuotesRespectsSemaphoreBoundPreservesOrderAndSpeedsUpInVirtualTime() = runTest {
        val items = (1..12).map { id -> sampleItem(id = id, assetName = "asset_$id") }

        val serialStart = currentTime
        val serialQuoted = fetchBatchQuotes(
            targets = items,
            maxConcurrency = 1,
            requestQuote = { item ->
                delay(100L)
                sampleQuote(item.assetName, uploadPrice = item.id)
            },
        )
        val serialElapsed = currentTime - serialStart
        assertEquals(1_200L, serialElapsed)

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val quotedCounts = mutableListOf<Int>()

        val parallelStart = currentTime
        val parallelQuoted = fetchBatchQuotes(
            targets = items,
            maxConcurrency = 4,
            requestQuote = { item ->
                val active = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(active, ::maxOf)
                try {
                    // Reverse-stagger delays so items finish out of input order
                    delay(100L + ((12 - item.id) * 5L))
                    sampleQuote(item.assetName, uploadPrice = item.id)
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            },
            onItemQuoted = { _, _, completed, total ->
                assertEquals(12, total)
                val _ = quotedCounts.add(completed)
            },
        )
        val parallelElapsed = currentTime - parallelStart

        assertEquals(4, peakInFlight.get())
        assertTrue(
            "Parallel quoting ($parallelElapsed ms) must be significantly faster than serial ($serialElapsed ms)",
            parallelElapsed < serialElapsed / 2,
        )
        assertEquals(items.map { it.id }, parallelQuoted.itemQuotes.keys.toList())
        assertEquals(serialQuoted.totalPriceLinden, parallelQuoted.totalPriceLinden)
        assertEquals((1..12).toList(), quotedCounts)
    }

    @Test
    fun fetchBatchQuotesPropagatesCancellationToInFlightWorkers() = runTest {
        val items = (1..6).map { id -> sampleItem(id = id, assetName = "cancel_quote_$id") }
        val started = AtomicInteger(0)
        val cancelled = AtomicInteger(0)
        val batchReady = CompletableDeferred<Unit>()

        val job = launch {
            val _ = fetchBatchQuotes(
                targets = items,
                maxConcurrency = 3,
                requestQuote = { item ->
                    if (started.incrementAndGet() == 3) {
                        val _ = batchReady.complete(Unit)
                    }
                    try {
                        delay(10_000L)
                        sampleQuote(item.assetName)
                    } catch (ce: CancellationException) {
                        val _ = cancelled.incrementAndGet()
                        throw ce
                    }
                },
            )
        }

        batchReady.await()
        assertEquals(3, started.get())
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals("All 3 in-flight quote workers must be cancelled", 3, cancelled.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun parallelRunnerBoundsLoadAndUploadConcurrencyIsolatesFailuresRequotesAndSpeedsUp() = runTest {
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()
        val items = (1..8).map { id ->
            sampleItem(id = id, assetName = "asset_$id", status = BulkUploadItemStatus.QUOTED)
        }
        val staleUrl = "https://sim.example.test/upload/stale_5"
        val freshUrl = "https://sim.example.test/upload/fresh_5"
        val initialQuotes = items.associate { item ->
            item.id to sampleQuote(
                name = item.assetName,
                folderId = if (item.id % 2 == 0) folderB else folderA,
                uploaderUrl = if (item.id == 5) staleUrl else "https://sim.example.test/upload/${item.id}",
            )
        }

        // Baseline serial timing (8 items * 100ms = 800ms)
        val serialStart = currentTime
        val _ = BulkUploadRunner.runSequentialBulkUpload(
            items = items,
            initialQuotes = initialQuotes.mapValues { (id, q) ->
                if (id == 5) q.copy(uploaderUrl = freshUrl) else q
            },
            requestFreshQuote = { sampleQuote(it.assetName) },
            confirmUpload = { quote, _ ->
                delay(100L)
                AssetUploadResult(UUID.randomUUID(), UUID.randomUUID(), quote.folderId, quote.uploadPrice)
            },
            maxConcurrency = 1,
        )
        val serialElapsed = currentTime - serialStart
        assertEquals(800L, serialElapsed)

        // Parallel run with maxConcurrency = 4, one failing item (#3), one expired quote (#5)
        val inFlightPayloads = AtomicInteger(0)
        val peakInFlightPayloads = AtomicInteger(0)
        val progressSnapshots = mutableListOf<Int>()

        val parallelStart = currentTime
        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = items,
            initialQuotes = initialQuotes,
            maxConcurrency = 4,
            requestFreshQuote = { item ->
                assertEquals(5, item.id)
                delay(20L)
                sampleQuote(item.assetName, folderId = folderA, uploaderUrl = freshUrl)
            },
            loadPayload = { item ->
                val active = inFlightPayloads.incrementAndGet()
                val _ = peakInFlightPayloads.accumulateAndGet(active, ::maxOf)
                delay(10L)
                item.payloadBytes
            },
            confirmUpload = { quote, _ ->
                try {
                    // Vary delays so later items complete before earlier items
                    delay(90L - (quote.name.substringAfter("_").toLong() * 5L))
                    if (quote.name == "asset_3") {
                        throw IllegalStateException("Asset 3 rejected")
                    }
                    if (quote.uploaderUrl == staleUrl) {
                        throw UploadQuoteExpiredException("One-time URL expired")
                    }
                    AssetUploadResult(
                        assetId = UUID.randomUUID(),
                        inventoryItemId = UUID.randomUUID(),
                        folderId = quote.folderId,
                        uploadPrice = quote.uploadPrice,
                    )
                } finally {
                    // Only decrement after final attempt (not before re-quote retry)
                    if (quote.uploaderUrl != staleUrl) {
                        val _ = inFlightPayloads.decrementAndGet()
                    }
                }
            },
            onProgress = { completed, _, _, _, _ ->
                val _ = progressSnapshots.add(completed)
            },
        )
        val parallelElapsed = currentTime - parallelStart

        assertEquals("Peak concurrent loaded payloads must stay bounded by semaphore", 4, peakInFlightPayloads.get())
        assertTrue(
            "Parallel upload ($parallelElapsed ms) must be significantly faster than serial ($serialElapsed ms)",
            parallelElapsed < serialElapsed / 2,
        )
        assertEquals(listOf(1, 2, 4, 5, 6, 7, 8), result.succeededItemIds)
        assertEquals(mapOf(3 to "Upload failed."), result.failedItemErrors)
        assertEquals(setOf(folderA, folderB), result.touchedFolderIds)
        assertEquals(1, result.requotedCount)
        assertEquals(8, progressSnapshots.last())
    }

    @Test
    fun parallelRunnerPropagatesCancellationWithoutRecordingPerItemErrors() = runTest {
        val items = (1..6).map { id -> sampleItem(id = id, assetName = "cancel_$id", status = BulkUploadItemStatus.QUOTED) }
        val quotes = items.associate { it.id to sampleQuote(it.assetName) }
        val started = AtomicInteger(0)
        val cancelled = AtomicInteger(0)
        val failedCallbacks = AtomicInteger(0)
        val workersStarted = CompletableDeferred<Unit>()

        val job = launch {
            val _ = BulkUploadRunner.runSequentialBulkUpload(
                items = items,
                initialQuotes = quotes,
                maxConcurrency = 3,
                requestFreshQuote = { sampleQuote(it.assetName) },
                confirmUpload = { quote, _ ->
                    if (started.incrementAndGet() == 3) {
                        val _ = workersStarted.complete(Unit)
                    }
                    try {
                        delay(10_000L)
                        AssetUploadResult(UUID.randomUUID(), UUID.randomUUID(), quote.folderId, quote.uploadPrice)
                    } catch (ce: CancellationException) {
                        val _ = cancelled.incrementAndGet()
                        throw ce
                    }
                },
                onItemUpdated = { _, status, _, _, _ ->
                    if (status == BulkUploadItemStatus.FAILED) {
                        val _ = failedCallbacks.incrementAndGet()
                    }
                },
            )
        }

        workersStarted.await()
        assertEquals(3, started.get())
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals("All 3 in-flight upload workers must be cancelled", 3, cancelled.get())
        assertEquals("Cancellation must not be reported as item FAILED status", 0, failedCallbacks.get())
    }

    @Test
    fun expiredBulkQuoteCannotAuthorizeHigherFeeOrDifferentPermissionsOrDestination() = runTest {
        val item = sampleItem(id = 1, status = BulkUploadItemStatus.QUOTED)
        val approved = sampleQuote(item.assetName, uploadPrice = 10)
        val replacements = listOf(
            approved.copy(uploadPrice = 11),
            approved.copy(nextOwnerMask = approved.nextOwnerMask xor AssetUploadLogic.PERM_TRANSFER),
            approved.copy(folderId = UUID.randomUUID()),
            approved.copy(assetType = "sound"),
            approved.copy(uploadScopeId = UUID.randomUUID()),
        )
        for (replacement in replacements) {
            var attempts = 0
            val result = BulkUploadRunner.runSequentialBulkUpload(
                items = listOf(item),
                initialQuotes = mapOf(item.id to approved),
                requestFreshQuote = { replacement.copy(uploaderUrl = "https://sim.example.test/new") },
                confirmUpload = { _, _ ->
                    attempts++
                    if (attempts == 1) throw UploadQuoteExpiredException("Expired")
                    error("Unapproved replacement must never be uploaded")
                },
                maxConcurrency = 2,
            )
            assertEquals(1, attempts)
            assertTrue(result.succeededItemIds.isEmpty())
            assertEquals(setOf(item.id), result.failedItemErrors.keys)
            assertEquals(1, result.requotedCount)
        }
    }

    @Test
    fun absentConfirmedQuoteCannotAutomaticallyChargeEvenWithStaleItemQuote() = runTest {
        val stale = sampleQuote("item_1")
        val item = sampleItem(id = 1, quote = stale, status = BulkUploadItemStatus.QUOTED)
        var requests = 0
        var uploads = 0
        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = listOf(item),
            initialQuotes = emptyMap(),
            requestFreshQuote = {
                requests++
                stale
            },
            confirmUpload = { quote, _ ->
                uploads++
                AssetUploadResult(UUID.randomUUID(), UUID.randomUUID(), quote.folderId, quote.uploadPrice)
            },
        )
        assertEquals(0, requests)
        assertEquals(0, uploads)
        assertTrue(result.succeededItemIds.isEmpty())
        assertEquals(setOf(item.id), result.failedItemErrors.keys)
    }

    @Test
    fun aggregateBulkQuoteRejectsIntegerOverflowInsteadOfShowingUnderstatedFee() = runTest {
        val items = listOf(sampleItem(id = 1), sampleItem(id = 2))
        val failure = runCatching {
            fetchBatchQuotes(items, requestQuote = { sampleQuote(it.assetName, uploadPrice = Int.MAX_VALUE) })
        }.exceptionOrNull()
        assertTrue(failure is ArithmeticException)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionStateFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun bulkQuoteUsesPerCategoryDefaultsWhenUnmodifiedAndHonorsExplicitToggleOverride() = runBlocking {
        // Untouched chips resolve to null so ViewerSession applies per-category defaults.
        assertNull(
            resolveBulkBatchNextOwnerMask(
                permManuallyEdited = false,
                permModify = true,
                permCopy = true,
                permTransfer = true,
            ),
        )
        val explicitMask = resolveBulkBatchNextOwnerMask(
            permManuallyEdited = true,
            permModify = false,
            permCopy = false,
            permTransfer = true,
        )
        assertEquals(
            (ObjectPermissionsLogic.PERM_MOVE or ObjectPermissionsLogic.PERM_TRANSFER).toInt(),
            explicitMask,
        )

        val customPerms = DefaultCreationPermissions(
            uploads = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = true,
                allowEveryoneCopy = false,
            ),
            scripts = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = false,
                nextOwnerTransfer = true,
                shareWithGroup = false,
                allowEveryoneCopy = true,
            ),
            notecards = CategoryDefaultPermissions(
                nextOwnerModify = true,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = true,
                allowEveryoneCopy = true,
            ),
        )

        val postedBodies = CopyOnWriteArrayList<Map<String, Any?>>()
        val fakeHttp = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val parsed = Llsd.parseXml(body).asLlsdMap()
                if (parsed != null) {
                    val _ = postedBodies.add(parsed)
                }
                val resp = Llsd.toXml(
                    mapOf(
                        "state" to "upload",
                        "uploader" to "https://sim.example.test/upload/bulk",
                        "upload_price" to 0,
                    ),
                )
                return HttpResponse(200, resp.toByteArray())
            }

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(
            http = fakeHttp,
            scope = scope,
            defaultCreationPermissions = { customPerms },
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionStateFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionStateFlow(
            session,
            "_capabilities",
            mapOf("NewFileAgentInventory" to "https://sim.example.test/cap/newfile"),
        )
        ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(session, UUID.randomUUID())
        }
        ViewerSession::class.java.getDeclaredField("sessionIdBacking").apply {
            isAccessible = true
            set(session, UUID.randomUUID())
        }
        val testCircuit = Circuit(
            scope,
            InetSocketAddress(
                InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)),
                9000,
            ),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        ViewerSession::class.java.getDeclaredField("circuit").apply {
            isAccessible = true
            set(session, testCircuit)
        }

        val textureItem = sampleItem(
            id = 1,
            fileName = "brick.png",
            assetName = "brick",
            kind = UploadAssetKind.IMAGE,
        )
        val scriptItem = BulkUploadItem(
            id = 2,
            sourceUri = "content://test/door.lsl",
            fileName = "door.lsl",
            assetName = "door",
            kind = UploadAssetKind.TEXT,
            status = BulkUploadItemStatus.READY,
            inspection = AssetInspection.Text(
                isLslScript = true,
                lineCount = 1,
                charCount = 28,
                previewSnippet = "default { state_entry() {} }",
                byteSize = 28,
            ),
            payloadBytes = "default { state_entry() {} }".toByteArray(),
        )
        val notecardItem = BulkUploadItem(
            id = 3,
            sourceUri = "content://test/readme.txt",
            fileName = "readme.txt",
            assetName = "readme",
            kind = UploadAssetKind.TEXT,
            status = BulkUploadItemStatus.READY,
            inspection = AssetInspection.Text(
                isLslScript = false,
                lineCount = 1,
                charCount = 11,
                previewSnippet = "Hello world",
                byteSize = 11,
            ),
            payloadBytes = "Hello world".toByteArray(),
        )

        try {
            // 1. Unmodified mixed batch (nextOwnerMask = null) sends per-category defaults.
            val unmodifiedMask = resolveBulkBatchNextOwnerMask(
                permManuallyEdited = false,
                permModify = customPerms.uploads.nextOwnerModify,
                permCopy = customPerms.uploads.nextOwnerCopy,
                permTransfer = customPerms.uploads.nextOwnerTransfer,
            )
            val _ = requestQuoteForBulkItem(
                session = session,
                defaultAssetName = "Asset",
                meshNotSupportedMsg = "Mesh not supported",
                item = textureItem,
                description = "bulk",
                targetFolderId = null,
                nextOwnerMask = unmodifiedMask,
            )
            val _ = requestQuoteForBulkItem(
                session = session,
                defaultAssetName = "Asset",
                meshNotSupportedMsg = "Mesh not supported",
                item = scriptItem,
                description = "bulk",
                targetFolderId = null,
                nextOwnerMask = unmodifiedMask,
            )
            val _ = requestQuoteForBulkItem(
                session = session,
                defaultAssetName = "Asset",
                meshNotSupportedMsg = "Mesh not supported",
                item = notecardItem,
                description = "bulk",
                targetFolderId = null,
                nextOwnerMask = unmodifiedMask,
            )

            assertEquals(3, postedBodies.size)
            assertEquals(customPerms.uploads.nextOwnerMask.toInt(), (postedBodies[0]["next_owner_mask"] as Number).toInt())
            assertEquals(customPerms.uploads.groupMask.toInt(), (postedBodies[0]["group_mask"] as Number).toInt())
            assertEquals(customPerms.uploads.everyoneMask.toInt(), (postedBodies[0]["everyone_mask"] as Number).toInt())

            assertEquals(customPerms.scripts.nextOwnerMask.toInt(), (postedBodies[1]["next_owner_mask"] as Number).toInt())
            assertEquals(customPerms.scripts.groupMask.toInt(), (postedBodies[1]["group_mask"] as Number).toInt())
            assertEquals(customPerms.scripts.everyoneMask.toInt(), (postedBodies[1]["everyone_mask"] as Number).toInt())

            assertEquals(customPerms.notecards.nextOwnerMask.toInt(), (postedBodies[2]["next_owner_mask"] as Number).toInt())
            assertEquals(customPerms.notecards.groupMask.toInt(), (postedBodies[2]["group_mask"] as Number).toInt())
            assertEquals(customPerms.notecards.everyoneMask.toInt(), (postedBodies[2]["everyone_mask"] as Number).toInt())

            // 2. Explicit user toggle override applies the override nextOwnerMask across the batch.
            postedBodies.clear()
            for (item in listOf(textureItem, scriptItem, notecardItem)) {
                val _ = requestQuoteForBulkItem(
                    session = session,
                    defaultAssetName = "Asset",
                    meshNotSupportedMsg = "Mesh not supported",
                    item = item,
                    description = "bulk",
                    targetFolderId = null,
                    nextOwnerMask = explicitMask,
                )
            }
            assertEquals(3, postedBodies.size)
            for (req in postedBodies) {
                assertEquals(explicitMask, (req["next_owner_mask"] as Number).toInt())
            }
            assertEquals(customPerms.uploads.groupMask.toInt(), (postedBodies[0]["group_mask"] as Number).toInt())
            assertEquals(customPerms.scripts.everyoneMask.toInt(), (postedBodies[1]["everyone_mask"] as Number).toInt())
            assertEquals(customPerms.notecards.groupMask.toInt(), (postedBodies[2]["group_mask"] as Number).toInt())
        } finally {
            testCircuit.close()
            scope.cancel()
        }
    }

    @Test
    fun localReceiptFailureDoesNotReclassifyPaidUploadAsRetryable() = runTest {
        val items = listOf(sampleItem(id = 1), sampleItem(id = 2))
        val quotes = items.associate { it.id to sampleQuote(it.assetName) }
        val status = mutableListOf<Pair<Int, BulkUploadItemStatus>>()
        val attempts = AtomicInteger()
        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = items,
            initialQuotes = quotes,
            requestFreshQuote = { error("No expiration") },
            maxConcurrency = 2,
            confirmUpload = { quote, _ ->
                val _ = attempts.incrementAndGet()
                AssetUploadResult(UUID.randomUUID(), UUID.randomUUID(), quote.folderId, quote.uploadPrice)
            },
            onItemUpdated = { id, state, _, _, _ -> val _ = status.add(id to state) },
            onItemUploaded = { item, _ ->
                if (item.id == 1) throw IllegalStateException("Local receipt failed")
            },
        )
        assertEquals(2, attempts.get())
        assertEquals(listOf(1, 2), result.succeededItemIds)
        assertTrue(result.failedItemErrors.isEmpty())
        assertTrue(status.contains(1 to BulkUploadItemStatus.UPLOADED))
        assertFalse(status.any { it.second == BulkUploadItemStatus.FAILED })
    }
}

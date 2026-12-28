package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.StandardWatchEventKinds
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class BulkUploadSpoolAndTrimRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubAudioTranscoder = object : AudioUploadTranscoder {
        override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult = error("Not expected in text/trim test")
    }

    private fun createHost(app: Application, prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.CONSTRAINED)
        return ViewerHost(app, prefs)
    }

    private fun writeTempTextFile(dir: File, name: String, content: String): File = File(dir, name).apply {
        writeText(content, Charsets.UTF_8)
    }

    private suspend fun awaitNotPreparing(controller: BulkUploadController) {
        repeat(100) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!controller.preparing && controller.queue.none { it.status == BulkUploadItemStatus.PREPARING }) {
                return
            }
            delay(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun enqueueUrisEnforcesQueueItemCapSpoolsPayloadsToDiskAndClearsOnDispose() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_spool_cap_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val tempDir = File(app.cacheDir, "bulk_test_inputs_${System.nanoTime()}").apply { val _ = mkdirs() }
        try {
            val file1 = writeTempTextFile(tempDir, "note1.txt", "Hello world 1")
            val file2 = writeTempTextFile(tempDir, "note2.txt", "Hello world 2")
            val file3 = writeTempTextFile(tempDir, "note3.txt", "Hello world 3")
            val stagedOverflow = writeTempTextFile(tempDir, "staged_overflow.txt", "overflow")

            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = stubAudioTranscoder,
                maxQueueItems = 2,
                maxSpoolBytes = DeviceTierDefaults.CONSTRAINED_BULK_UPLOAD_MAX_SPOOL_BYTES,
                minFreeSpaceBytes = 0L,
            )

            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1), Uri.fromFile(file2), Uri.fromFile(file3)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("note1.txt", "note2.txt", "note3.txt"),
                stagedPaths = listOf(null, null, stagedOverflow.absolutePath),
            )
            awaitNotPreparing(controller)

            assertEquals(3, controller.queue.size)
            val readyItems = controller.queue.filter { it.status == BulkUploadItemStatus.READY }
            val skippedItems = controller.queue.filter { it.status == BulkUploadItemStatus.SKIPPED }
            assertEquals("Queue states: ${controller.queue.map { it.status to it.skipReason }}", 2, readyItems.size)
            assertEquals(1, skippedItems.size)
            assertFalse("Overflow staged file must be deleted immediately", stagedOverflow.exists())
            assertNotNull(skippedItems.first().skipReason)

            for (item in readyItems) {
                assertNull("Spooled item must not retain payloadBytes in RAM", item.payloadBytes)
                assertNotNull("Spooled item must record spooledPayloadPath", item.spooledPayloadPath)
                assertTrue("Spooled item must record positive encodedByteSize", item.encodedByteSize > 0L)
                assertTrue("Spooled file must exist on disk", File(item.spooledPayloadPath!!).isFile)
                assertTrue(item.isUploadableNow)
            }

            val activeSpoolDir = controller.spoolDirPath
            assertNotNull(activeSpoolDir)
            assertEquals(activeSpoolDir, host.activeBulkUploadSpoolDirPath)

            // Disposing the controller removes the spool directory and unregisters active keep-path
            controller.dispose()
            assertNull(controller.spoolDirPath)
            assertNull(host.activeBulkUploadSpoolDirPath)
            assertFalse("Spool dir must be deleted on dispose", File(activeSpoolDir!!).exists())
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun enqueueUrisSkipsItemsExceedingSpoolByteBudget() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_spool_budget_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val tempDir = File(app.cacheDir, "bulk_budget_inputs_${System.nanoTime()}").apply { val _ = mkdirs() }
        try {
            val file1 = writeTempTextFile(tempDir, "script1.lsl", "default { state_entry() { llOwnerSay(\"one\"); } }")
            val file2 = writeTempTextFile(tempDir, "script2.lsl", "default { state_entry() { llOwnerSay(\"two\"); } }")

            // Allow file1 but reject file2 based on cumulative byte budget
            val budgetBytes = file1.length() + 10L
            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = stubAudioTranscoder,
                maxQueueItems = 10,
                maxSpoolBytes = budgetBytes,
                minFreeSpaceBytes = 0L,
            )

            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1), Uri.fromFile(file2)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("script1.lsl", "script2.lsl"),
            )
            awaitNotPreparing(controller)

            assertEquals(BulkUploadItemStatus.READY, controller.queue[0].status)
            assertNull(controller.queue[0].payloadBytes)
            assertNotNull(controller.queue[0].spooledPayloadPath)

            assertEquals(BulkUploadItemStatus.SKIPPED, controller.queue[1].status)
            assertNull(controller.queue[1].spooledPayloadPath)
            assertNotNull(controller.queue[1].skipReason)

            controller.clear()
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun viewerHostTrimMemoryEvictsThumbnailsByTierWhilePreservingQueuedSpooledItems() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_trim_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val controller = BulkUploadController(
            host = host,
            ctx = app,
            scope = scope,
            audioTranscoder = stubAudioTranscoder,
            minFreeSpaceBytes = 0L,
        )
        val spoolDir = BulkUploadSpooler.createSessionDir(app.cacheDir)
        val staleDir = File(File(app.cacheDir, BulkUploadSpooler.SPOOL_DIR_NAME), "spool_stale_trim").apply {
            val _ = mkdirs()
        }
        val staleFile = File(staleDir, "orphan.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val spoolParentWatch = FileSystems.getDefault().newWatchService()
        val _ = staleDir.parentFile!!.toPath().register(spoolParentWatch, StandardWatchEventKinds.ENTRY_DELETE)

        try {
            host.activeBulkUploadSpoolDirPath = spoolDir.absolutePath
            val readySpool = (
                BulkUploadSpooler.writePayload(
                    spoolDir = spoolDir,
                    itemId = 1,
                    payloadBytes = byteArrayOf(7, 8, 9),
                    currentSpooledBytes = 0L,
                    minFreeSpaceBytes = 0L,
                ) as BulkSpoolWriteResult.Written
                ).file

            val readyBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val uploadedBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val skippedBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

            controller.queue = listOf(
                BulkUploadItem(
                    id = 1,
                    sourceUri = "content://test/ready.png",
                    spooledPayloadPath = readySpool.absolutePath,
                    encodedByteSize = 3L,
                    fileName = "ready.png",
                    assetName = "ready",
                    kind = UploadAssetKind.IMAGE,
                    status = BulkUploadItemStatus.READY,
                ),
                BulkUploadItem(
                    id = 2,
                    sourceUri = "content://test/uploaded.png",
                    fileName = "uploaded.png",
                    assetName = "uploaded",
                    kind = UploadAssetKind.IMAGE,
                    status = BulkUploadItemStatus.UPLOADED,
                ),
                BulkUploadItem(
                    id = 3,
                    sourceUri = "content://test/skipped.png",
                    fileName = "skipped.png",
                    assetName = "skipped",
                    kind = UploadAssetKind.IMAGE,
                    status = BulkUploadItemStatus.SKIPPED,
                    skipReason = "Skipped",
                ),
            )
            controller.thumbnails = mapOf(
                1 to readyBmp,
                2 to uploadedBmp,
                3 to skippedBmp,
            )

            val collectJob = launch {
                host.bulkUploadTrimEvent.drop(1).collect { event ->
                    controller.trimMemory(event.tier)
                }
            }
            yield()

            // NORMAL trim recycles UPLOADED and SKIPPED thumbnails while keeping READY thumbnail and spool file
            host.trimMemory(MemoryTrimTier.NORMAL)
            yield()
            assertEquals(1L, host.bulkUploadTrimEvent.value.sequence)
            assertEquals(MemoryTrimTier.NORMAL, host.bulkUploadTrimEvent.value.tier)
            assertTrue(uploadedBmp.isRecycled)
            assertTrue(skippedBmp.isRecycled)
            assertFalse(readyBmp.isRecycled)
            assertEquals(setOf(1), controller.thumbnails.keys)
            assertTrue("Active spooled payload must survive NORMAL trim", readySpool.isFile)

            // AGGRESSIVE trim recycles all remaining thumbnails while preserving queued item and spool file
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            yield()
            assertEquals(2L, host.bulkUploadTrimEvent.value.sequence)
            assertEquals(MemoryTrimTier.AGGRESSIVE, host.bulkUploadTrimEvent.value.tier)
            assertTrue(readyBmp.isRecycled)
            assertTrue(controller.thumbnails.isEmpty())
            assertEquals(3, controller.queue.size)
            assertTrue("Queued item must remain uploadable from disk after AGGRESSIVE trim", controller.queue[0].isUploadableNow)
            assertTrue("Active spooled payload must survive AGGRESSIVE trim", readySpool.isFile)

            // Background trimMemory sweep should remove stale spool dir while keeping active spool dir
            while (staleFile.exists()) {
                val key = spoolParentWatch.poll(5, TimeUnit.SECONDS) ?: break
                val _ = key.pollEvents()
                val _ = key.reset()
            }
            assertFalse("Stale spool file must be swept on trimMemory", staleFile.exists())
            assertTrue("Active spool file must be protected from trimMemory sweep", readySpool.isFile)

            collectJob.cancel()
        } finally {
            spoolParentWatch.close()
            host.activeBulkUploadSpoolDirPath = null
            val _ = BulkUploadSpooler.deleteSessionDir(spoolDir.absolutePath)
            val _ = staleDir.deleteRecursively()
            controller.dispose()
            scope.cancel()
        }
    }

    @Test
    fun partialUploadPreservesUserSkippedSpoolAndBatchFilesUntilUnSkippedAndUploaded() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_partial_skip_spool_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tempDir = File(app.cacheDir, "bulk_partial_skip_inputs_${System.nanoTime()}").apply { val _ = mkdirs() }
        val stagedBatchDir = File(app.cacheDir, "inbound_share_batch_${System.nanoTime()}").apply { val _ = mkdirs() }
        val uploadedPayloads = mutableListOf<Pair<String, ByteArray>>()
        val folderId = UUID.randomUUID()
        try {
            val file1 = writeTempTextFile(stagedBatchDir, "note_upload.txt", "First note body")
            val file2 = writeTempTextFile(stagedBatchDir, "note_skipped.txt", "Second note preserved body")

            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = stubAudioTranscoder,
                minFreeSpaceBytes = 0L,
                confirmUpload = { quote, payload ->
                    val _ = uploadedPayloads.add(quote.name to payload)
                    AssetUploadResult(
                        assetId = UUID.randomUUID(),
                        inventoryItemId = UUID.randomUUID(),
                        folderId = quote.folderId,
                        uploadPrice = quote.uploadPrice,
                    )
                },
                refreshBalance = {},
            )
            controller.batchDirPath = stagedBatchDir.absolutePath

            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1), Uri.fromFile(file2)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("note_upload.txt", "note_skipped.txt"),
                stagedPaths = listOf(file1.absolutePath, file2.absolutePath),
            )
            awaitNotPreparing(controller)

            assertEquals(2, controller.queue.size)
            val firstItem = controller.queue[0]
            val secondItem = controller.queue[1]
            val activeSpoolDir = requireNotNull(controller.spoolDirPath)
            val skippedSpoolPath = requireNotNull(secondItem.spooledPayloadPath)
            val expectedSecondBytes = requireNotNull(BulkUploadSpooler.readPayload(skippedSpoolPath))

            // User skips the second item before confirming upload of the first item.
            controller.toggleSkipItem(secondItem.id)
            assertEquals(BulkUploadItemStatus.SKIPPED, controller.queue[1].status)
            assertTrue(controller.queue[1].userSkipped)

            val firstQuote = AssetUploadQuote(
                assetType = "notecard",
                inventoryType = "notecard",
                assetTypeCode = 7,
                invTypeCode = 7,
                folderId = folderId,
                name = firstItem.assetName,
                description = "",
                nextOwnerMask = 0,
                uploaderUrl = "https://example.invalid/upload/1",
                uploadPrice = 0,
            )
            controller.quoteState = BatchUploadQuoteState.Quoted(
                itemQuotes = mapOf(firstItem.id to firstQuote),
                totalPriceLinden = 0,
                compatibleCount = 1,
            )

            val firstUploadFinished = CompletableDeferred<Unit>()
            controller.quoteAndConfirm(
                onlyFailed = false,
                hasUploadCap = true,
                isUploading = false,
                assetDesc = "",
                targetFolderId = folderId,
                resolvedDestLabel = "Notecards",
                permMask = 0,
                balanceLinden = 100,
                onStartUploading = {},
                onFinishUploading = { val _ = firstUploadFinished.complete(Unit) },
                onStatusNotice = {},
                onClearUploadError = {},
                onReceiptAdded = {},
            )
            val firstPayment = host.paymentTarget.value as? PaymentTarget.BulkAssetUploadFee
            assertNotNull("Expected bulk payment confirmation modal for first item", firstPayment)
            firstPayment!!.onConfirmUpload()

            withTimeout(5_000L) { firstUploadFinished.await() }
            assertTrue("First partial upload did not finish", firstUploadFinished.isCompleted)
            assertTrue("Expected Completed quoteState, got ${controller.quoteState}", controller.quoteState is BatchUploadQuoteState.Completed)
            assertEquals(1, uploadedPayloads.size)

            // Skipped item's spool directory, spool file, and staged batch dir must survive partial upload.
            assertEquals(activeSpoolDir, controller.spoolDirPath)
            assertTrue("Active spool dir must be preserved while skipped item references it", File(activeSpoolDir).isDirectory)
            assertTrue("Skipped item spool file must remain on disk", File(skippedSpoolPath).isFile)
            assertEquals(stagedBatchDir.absolutePath, controller.batchDirPath)
            assertTrue("Staged file for skipped item must remain on disk", file2.isFile)

            // Unskip the second item and verify its spool payload is readable and uploadable.
            controller.toggleSkipItem(secondItem.id)
            val restoredSecond = controller.queue.first { it.id == secondItem.id }
            assertEquals(BulkUploadItemStatus.READY, restoredSecond.status)
            assertFalse(restoredSecond.userSkipped)
            val restoredSpoolPath = requireNotNull(restoredSecond.spooledPayloadPath)
            val readBackBytes = BulkUploadSpooler.readPayload(restoredSpoolPath)
            assertNotNull("Unskipped item spool payload must still be readable", readBackBytes)
            assertTrue("Unskipped payload bytes must match original spooled data", expectedSecondBytes.contentEquals(readBackBytes))

            val secondQuote = firstQuote.copy(
                name = restoredSecond.assetName,
                uploaderUrl = "https://example.invalid/upload/2",
            )
            controller.quoteState = BatchUploadQuoteState.Quoted(
                itemQuotes = mapOf(restoredSecond.id to secondQuote),
                totalPriceLinden = 0,
                compatibleCount = 1,
            )
            val secondUploadFinished = CompletableDeferred<Unit>()
            controller.quoteAndConfirm(
                onlyFailed = false,
                hasUploadCap = true,
                isUploading = false,
                assetDesc = "",
                targetFolderId = folderId,
                resolvedDestLabel = "Notecards",
                permMask = 0,
                balanceLinden = 100,
                onStartUploading = {},
                onFinishUploading = { val _ = secondUploadFinished.complete(Unit) },
                onStatusNotice = {},
                onClearUploadError = {},
                onReceiptAdded = {},
            )
            val secondPayment = host.paymentTarget.value as? PaymentTarget.BulkAssetUploadFee
            assertNotNull("Expected bulk payment confirmation modal for unskipped item", secondPayment)
            secondPayment!!.onConfirmUpload()

            withTimeout(5_000L) { secondUploadFinished.await() }
            assertTrue("Second upload did not finish", secondUploadFinished.isCompleted)
            assertEquals(2, uploadedPayloads.size)
            assertTrue("Second uploaded payload must match preserved spool bytes", expectedSecondBytes.contentEquals(uploadedPayloads[1].second))

            // Once no items reference spool or staged files, both directories are cleaned up.
            assertNull(controller.spoolDirPath)
            assertNull(controller.batchDirPath)
            assertFalse("Spool dir should be deleted after all referenced items finish", File(activeSpoolDir).exists())
            assertFalse("Batch dir should be deleted after all staged items finish", stagedBatchDir.exists())

            controller.dispose()
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
            val _ = stagedBatchDir.deleteRecursively()
        }
    }

    @Test
    fun bulkUploadControllerCoalescesFolderSyncAndBalanceRefreshOncePerBatch() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_coalesced_sync_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tempDir = File(app.cacheDir, "bulk_coalesced_inputs_${System.nanoTime()}").apply { val _ = mkdirs() }
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()
        val syncedFolderCalls = mutableListOf<Set<UUID>>()
        var refreshBalanceCalls = 0
        try {
            val file1 = writeTempTextFile(tempDir, "note1.txt", "Body 1")
            val file2 = writeTempTextFile(tempDir, "note2.txt", "Body 2")
            val file3 = writeTempTextFile(tempDir, "note3.txt", "Body 3")

            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = stubAudioTranscoder,
                minFreeSpaceBytes = 0L,
                confirmUpload = { quote, _ ->
                    AssetUploadResult(
                        assetId = UUID.randomUUID(),
                        inventoryItemId = UUID.randomUUID(),
                        folderId = quote.folderId,
                        uploadPrice = quote.uploadPrice,
                    )
                },
                syncFolders = { folderIds ->
                    val _ = syncedFolderCalls.add(folderIds.toSet())
                },
                refreshBalance = {
                    refreshBalanceCalls++
                },
            )

            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1), Uri.fromFile(file2), Uri.fromFile(file3)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("note1.txt", "note2.txt", "note3.txt"),
            )
            awaitNotPreparing(controller)

            assertEquals(3, controller.queue.size)
            val quotes = controller.queue.mapIndexed { idx, item ->
                val targetFolder = if (idx < 2) folderA else folderB
                item.id to AssetUploadQuote(
                    assetType = "notecard",
                    inventoryType = "notecard",
                    assetTypeCode = 7,
                    invTypeCode = 7,
                    folderId = targetFolder,
                    name = item.assetName,
                    description = "",
                    nextOwnerMask = 0,
                    uploaderUrl = "https://example.invalid/upload/${item.id}",
                    uploadPrice = 0,
                )
            }.toMap()
            controller.quoteState = BatchUploadQuoteState.Quoted(
                itemQuotes = quotes,
                totalPriceLinden = 0,
                compatibleCount = 3,
            )

            val uploadFinished = CompletableDeferred<Unit>()
            controller.quoteAndConfirm(
                onlyFailed = false,
                hasUploadCap = true,
                isUploading = false,
                assetDesc = "",
                targetFolderId = folderA,
                resolvedDestLabel = "Notecards",
                permMask = 0,
                balanceLinden = 100,
                onStartUploading = {},
                onFinishUploading = { val _ = uploadFinished.complete(Unit) },
                onStatusNotice = {},
                onClearUploadError = {},
                onReceiptAdded = {},
            )
            val payment = host.paymentTarget.value as? PaymentTarget.BulkAssetUploadFee
            assertNotNull("Expected bulk payment confirmation modal", payment)
            payment!!.onConfirmUpload()

            withTimeout(5_000L) { uploadFinished.await() }
            assertEquals(
                BatchUploadQuoteState.Completed(succeededCount = 3, failedCount = 0, skippedCount = 0),
                controller.quoteState,
            )
            assertEquals("Batch folder sync must be called exactly once", 1, syncedFolderCalls.size)
            assertEquals(setOf(folderA, folderB), syncedFolderCalls.single())
            assertEquals("Balance refresh must be called exactly once at batch end", 1, refreshBalanceCalls)
            controller.dispose()
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun bulkUploadControllerIgnoresTransientBatchFolderSyncFailure() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_sync_error_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tempDir = File(app.cacheDir, "bulk_sync_error_inputs_${System.nanoTime()}").apply { val _ = mkdirs() }
        val folderId = UUID.randomUUID()
        var syncAttempts = 0
        var refreshBalanceCalls = 0
        try {
            val file1 = writeTempTextFile(tempDir, "note1.txt", "Body 1")

            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = stubAudioTranscoder,
                minFreeSpaceBytes = 0L,
                confirmUpload = { quote, _ ->
                    AssetUploadResult(
                        assetId = UUID.randomUUID(),
                        inventoryItemId = UUID.randomUUID(),
                        folderId = quote.folderId,
                        uploadPrice = quote.uploadPrice,
                    )
                },
                syncFolders = {
                    syncAttempts++
                    throw java.io.IOException("Transient folder sync failure")
                },
                refreshBalance = {
                    refreshBalanceCalls++
                },
            )

            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("note1.txt"),
            )
            awaitNotPreparing(controller)

            val item = controller.queue.single()
            val quote = AssetUploadQuote(
                assetType = "notecard",
                inventoryType = "notecard",
                assetTypeCode = 7,
                invTypeCode = 7,
                folderId = folderId,
                name = item.assetName,
                description = "",
                nextOwnerMask = 0,
                uploaderUrl = "https://example.invalid/upload/1",
                uploadPrice = 0,
            )
            controller.quoteState = BatchUploadQuoteState.Quoted(
                itemQuotes = mapOf(item.id to quote),
                totalPriceLinden = 0,
                compatibleCount = 1,
            )

            val uploadFinished = CompletableDeferred<Unit>()
            controller.quoteAndConfirm(
                onlyFailed = false,
                hasUploadCap = true,
                isUploading = false,
                assetDesc = "",
                targetFolderId = folderId,
                resolvedDestLabel = "Notecards",
                permMask = 0,
                balanceLinden = 100,
                onStartUploading = {},
                onFinishUploading = { val _ = uploadFinished.complete(Unit) },
                onStatusNotice = {},
                onClearUploadError = {},
                onReceiptAdded = {},
            )
            val payment = host.paymentTarget.value as? PaymentTarget.BulkAssetUploadFee
            assertNotNull("Expected bulk payment confirmation modal", payment)
            payment!!.onConfirmUpload()

            withTimeout(5_000L) { uploadFinished.await() }
            assertEquals(1, syncAttempts)
            assertEquals(1, refreshBalanceCalls)
            assertEquals(
                BatchUploadQuoteState.Completed(succeededCount = 1, failedCount = 0, skippedCount = 0),
                controller.quoteState,
            )
            controller.dispose()
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }
}

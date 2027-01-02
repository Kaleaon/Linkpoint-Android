package app.linkpoint.viewer.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.MicPcmCaptureBuffer
import app.linkpoint.core.audio.SoundChunkPlan
import app.linkpoint.core.audio.SplitSoundChunk
import app.linkpoint.core.audio.StagedWavSoundChunk
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.viewer.CacheOperationState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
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

    private suspend fun awaitCacheOperationIdle(host: ViewerHost) {
        val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (host.cacheOperationState.value is CacheOperationState.Running && System.nanoTime() < deadlineNanos) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            yield()
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(
            "Timed out waiting for cache operation to finish",
            host.cacheOperationState.value is CacheOperationState.Running,
        )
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

    @Test
    fun shouldDisposeBulkUploadControllerOnDisposeDistinguishesRecreationFromExit() {
        assertTrue(
            "Non-Activity host must dispose immediately",
            shouldDisposeBulkUploadControllerOnDispose(activity = null, lifecycleState = Lifecycle.State.CREATED),
        )

        val finishingActivity = object : Activity() {
            override fun isFinishing(): Boolean = true
            override fun isChangingConfigurations(): Boolean = false
        }
        assertTrue(
            "Finishing Activity must dispose even when stopped/destroyed",
            shouldDisposeBulkUploadControllerOnDispose(finishingActivity, Lifecycle.State.DESTROYED),
        )

        val configChangeActivity = object : Activity() {
            override fun isFinishing(): Boolean = false
            override fun isChangingConfigurations(): Boolean = true
        }
        assertFalse(
            "Configuration change must retain controller",
            shouldDisposeBulkUploadControllerOnDispose(configChangeActivity, Lifecycle.State.RESUMED),
        )

        val activeActivity = object : Activity() {
            override fun isFinishing(): Boolean = false
            override fun isChangingConfigurations(): Boolean = false
        }
        assertFalse(
            "Background Activity destruction (lifecycle < STARTED) must retain controller",
            shouldDisposeBulkUploadControllerOnDispose(activeActivity, Lifecycle.State.DESTROYED),
        )
        assertFalse(
            "Stopped Activity (CREATED) must retain controller",
            shouldDisposeBulkUploadControllerOnDispose(activeActivity, Lifecycle.State.CREATED),
        )
        assertTrue(
            "Explicit screen exit while STARTED must dispose controller",
            shouldDisposeBulkUploadControllerOnDispose(activeActivity, Lifecycle.State.STARTED),
        )
        assertTrue(
            "Explicit screen exit while RESUMED must dispose controller",
            shouldDisposeBulkUploadControllerOnDispose(activeActivity, Lifecycle.State.RESUMED),
        )
    }

    @Test
    fun bulkUploadControllerStoreRetainsPerHostAndCancelsOwnedScopeOnDispose() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_store_retain_test")
        val activityController = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val stagedBatchDir = File(File(app.cacheDir, "inbound_shares"), "batch_store_${System.nanoTime()}").apply {
            val _ = mkdirs()
        }
        try {
            val file1 = writeTempTextFile(stagedBatchDir, "note_a.txt", "Alpha body")
            val controller1 = BulkUploadControllerStore.getOrCreate(host, activityController.get(), stubAudioTranscoder)
            val controller2 = BulkUploadControllerStore.getOrCreate(host, activityController.get(), stubAudioTranscoder)
            assertSame("Store must return same BulkUploadController per ViewerHost", controller1, controller2)
            assertSame(controller1, BulkUploadControllerStore.peek(host))
            assertTrue("Owned retained scope must be active", controller1.isScopeActive)

            controller1.batchDirPath = stagedBatchDir.absolutePath
            assertEquals(stagedBatchDir.absolutePath, host.activeBulkUploadBatchDirPath)

            controller1.enqueueUris(
                uris = listOf(Uri.fromFile(file1)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("note_a.txt"),
                stagedPaths = listOf(file1.absolutePath),
            )
            awaitNotPreparing(controller1)

            val activeSpoolDir = requireNotNull(controller1.spoolDirPath)
            assertEquals(activeSpoolDir, host.activeBulkUploadSpoolDirPath)
            assertTrue(File(activeSpoolDir).isDirectory)

            BulkUploadControllerStore.dispose(host, controller1)
            assertNull("Disposed controller must be evicted from store", BulkUploadControllerStore.peek(host))
            assertFalse("Owned scope must be cancelled on dispose", controller1.isScopeActive)
            assertTrue("Queue must be cleared on dispose", controller1.queue.isEmpty())
            assertNull(host.activeBulkUploadSpoolDirPath)
            assertNull(host.activeBulkUploadBatchDirPath)
            assertFalse("Spool dir must be deleted on dispose", File(activeSpoolDir).exists())
            assertFalse("Batch dir must be deleted on dispose", stagedBatchDir.exists())
        } finally {
            BulkUploadControllerStore.peek(host)?.let { BulkUploadControllerStore.dispose(host, it) }
            val _ = activityController.destroy()
            val _ = stagedBatchDir.deleteRecursively()
        }
    }

    @Test
    fun hostLogoutDisposesRetainedBulkUploadControllerAndDeletesSpoolAndBatchDirs() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_store_logout_test")
        val stagedBatchDir = File(File(app.cacheDir, "inbound_shares"), "batch_logout_${System.nanoTime()}").apply {
            val _ = mkdirs()
        }
        try {
            val file1 = writeTempTextFile(stagedBatchDir, "logout_note.txt", "Logout body")
            val controller = BulkUploadControllerStore.getOrCreate(host, app, stubAudioTranscoder)
            controller.batchDirPath = stagedBatchDir.absolutePath
            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("logout_note.txt"),
                stagedPaths = listOf(file1.absolutePath),
            )
            awaitNotPreparing(controller)

            val activeSpoolDir = requireNotNull(controller.spoolDirPath)
            assertTrue(File(activeSpoolDir).isDirectory)
            assertEquals(activeSpoolDir, host.activeBulkUploadSpoolDirPath)
            assertEquals(stagedBatchDir.absolutePath, host.activeBulkUploadBatchDirPath)

            host.logout()
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertNull("Logout must evict retained BulkUploadController", BulkUploadControllerStore.peek(host))
            assertFalse("Logout must cancel retained controller scope", controller.isScopeActive)
            assertTrue("Logout must clear queued items", controller.queue.isEmpty())
            assertNull("Logout must clear activeBulkUploadSpoolDirPath", host.activeBulkUploadSpoolDirPath)
            assertNull("Logout must clear activeBulkUploadBatchDirPath", host.activeBulkUploadBatchDirPath)
            assertFalse("Logout must delete active spool directory", File(activeSpoolDir).exists())
            assertFalse("Logout must delete active staged batch directory", stagedBatchDir.exists())
        } finally {
            BulkUploadControllerStore.dispose(host)
            val _ = stagedBatchDir.deleteRecursively()
        }
    }

    @Test
    fun switchToSavedAccountDisposesRetainedBulkUploadControllerAndDeletesSpoolAndBatchDirs() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_store_grid_switch_test")
        val stagedBatchDir = File(File(app.cacheDir, "inbound_shares"), "batch_switch_${System.nanoTime()}").apply {
            val _ = mkdirs()
        }
        try {
            val file1 = writeTempTextFile(stagedBatchDir, "switch_note.txt", "Switch body")
            val controller = BulkUploadControllerStore.getOrCreate(host, app, stubAudioTranscoder)
            controller.batchDirPath = stagedBatchDir.absolutePath
            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("switch_note.txt"),
                stagedPaths = listOf(file1.absolutePath),
            )
            awaitNotPreparing(controller)

            val activeSpoolDir = requireNotNull(controller.spoolDirPath)
            assertTrue(File(activeSpoolDir).isDirectory)

            val targetAccount = SavedAccountProfile(
                gridKey = Grid.ADITI.key,
                gridLabel = Grid.ADITI.label,
                residentName = "Beta Tester",
                startLocation = "last",
            )
            host.switchToSavedAccount(targetAccount)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertNull("Grid/account switch must evict retained BulkUploadController", BulkUploadControllerStore.peek(host))
            assertFalse("Grid/account switch must cancel retained controller scope", controller.isScopeActive)
            assertTrue("Grid/account switch must clear queued items", controller.queue.isEmpty())
            assertNull("Grid/account switch must clear activeBulkUploadSpoolDirPath", host.activeBulkUploadSpoolDirPath)
            assertNull("Grid/account switch must clear activeBulkUploadBatchDirPath", host.activeBulkUploadBatchDirPath)
            assertFalse("Grid/account switch must delete active spool directory", File(activeSpoolDir).exists())
            assertFalse("Grid/account switch must delete active staged batch directory", stagedBatchDir.exists())
        } finally {
            BulkUploadControllerStore.dispose(host)
            val _ = stagedBatchDir.deleteRecursively()
        }
    }

    @Test
    fun clearActiveAndAllGridCachesDisposeRetainedBulkUploadControllerAndSweepSpoolDirs() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_store_cache_clear_test")
        val originalWebViewBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val stagingRoot = File(app.cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val activeBatchDir1 = File(stagingRoot, "batch_clear_active_${System.nanoTime()}").apply { val _ = mkdirs() }
        val activeBatchDir2 = File(stagingRoot, "batch_clear_all_${System.nanoTime()}").apply { val _ = mkdirs() }
        val staleSpoolDir = File(File(app.cacheDir, BulkUploadSpooler.SPOOL_DIR_NAME), "spool_stale_${System.nanoTime()}").apply {
            val _ = mkdirs()
        }
        try {
            val staleFile = writeTempTextFile(staleSpoolDir, "stale.bin", "stale")
            val file1 = writeTempTextFile(activeBatchDir1, "active_clear.txt", "Active grid clear payload")
            val controller1 = BulkUploadControllerStore.getOrCreate(host, app, stubAudioTranscoder)
            controller1.batchDirPath = activeBatchDir1.absolutePath
            controller1.enqueueUris(
                uris = listOf(Uri.fromFile(file1)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("active_clear.txt"),
                stagedPaths = listOf(file1.absolutePath),
            )
            awaitNotPreparing(controller1)

            val spoolDir1 = requireNotNull(controller1.spoolDirPath)
            assertTrue(File(spoolDir1).isDirectory)
            assertTrue(staleFile.isFile)

            host.clearAllCaches()
            awaitCacheOperationIdle(host)

            assertNull("Active grid cache clear must evict BulkUploadController", BulkUploadControllerStore.peek(host))
            assertFalse("Active grid cache clear must cancel controller scope", controller1.isScopeActive)
            assertNull("Active grid cache clear must clear spool path", host.activeBulkUploadSpoolDirPath)
            assertNull("Active grid cache clear must clear batch path", host.activeBulkUploadBatchDirPath)
            assertFalse("Active grid cache clear must delete active spool dir", File(spoolDir1).exists())
            assertFalse("Active grid cache clear must delete active batch dir", activeBatchDir1.exists())
            assertFalse("Active grid cache clear must sweep stale spool dir", staleFile.exists())

            val file2 = writeTempTextFile(activeBatchDir2, "all_clear.txt", "All grids clear payload")
            val controller2 = BulkUploadControllerStore.getOrCreate(host, app, stubAudioTranscoder)
            controller2.batchDirPath = activeBatchDir2.absolutePath
            controller2.enqueueUris(
                uris = listOf(Uri.fromFile(file2)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("all_clear.txt"),
                stagedPaths = listOf(file2.absolutePath),
            )
            awaitNotPreparing(controller2)

            val spoolDir2 = requireNotNull(controller2.spoolDirPath)
            assertTrue(File(spoolDir2).isDirectory)

            host.clearAllGridCaches()
            awaitCacheOperationIdle(host)

            assertNull("All grids cache clear must evict BulkUploadController", BulkUploadControllerStore.peek(host))
            assertFalse("All grids cache clear must cancel controller scope", controller2.isScopeActive)
            assertNull("All grids cache clear must clear spool path", host.activeBulkUploadSpoolDirPath)
            assertNull("All grids cache clear must clear batch path", host.activeBulkUploadBatchDirPath)
            assertFalse("All grids cache clear must delete active spool dir", File(spoolDir2).exists())
            assertFalse("All grids cache clear must delete active batch dir", activeBatchDir2.exists())
        } finally {
            host.webViewStorage.backend = originalWebViewBackend
            BulkUploadControllerStore.dispose(host)
            val _ = activeBatchDir1.deleteRecursively()
            val _ = activeBatchDir2.deleteRecursively()
            val _ = staleSpoolDir.deleteRecursively()
        }
    }

    @Test
    fun quoteAndConfirmInvalidatesStaleScopedQuotesInsteadOfOpeningConfirmationModal() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_stale_quote_invalidation_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tempDir = File(app.cacheDir, "bulk_stale_quote_${System.nanoTime()}").apply { val _ = mkdirs() }
        val folderId = UUID.randomUUID()
        try {
            val file1 = writeTempTextFile(tempDir, "stale_quote.txt", "Stale quote payload")
            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = stubAudioTranscoder,
                minFreeSpaceBytes = 0L,
            )

            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("stale_quote.txt"),
            )
            awaitNotPreparing(controller)

            val item = controller.queue.single()
            val staleScopedQuote = AssetUploadQuote(
                assetType = "notecard",
                inventoryType = "notecard",
                assetTypeCode = 7,
                invTypeCode = 7,
                folderId = folderId,
                name = item.assetName,
                description = "",
                nextOwnerMask = 0,
                uploaderUrl = "https://example.invalid/upload/stale",
                uploadPrice = 10,
                uploadScopeId = UUID.randomUUID(),
            )
            assertFalse(
                "Quote bound to another session scope must not be current",
                host.session.isAssetUploadQuoteCurrent(staleScopedQuote),
            )
            controller.queue = controller.queue.map {
                it.copy(status = BulkUploadItemStatus.QUOTED, quote = staleScopedQuote)
            }
            controller.quoteState = BatchUploadQuoteState.Quoted(
                itemQuotes = mapOf(item.id to staleScopedQuote),
                totalPriceLinden = 10,
                compatibleCount = 1,
            )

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
                onFinishUploading = {},
                onStatusNotice = {},
                onClearUploadError = {},
                onReceiptAdded = {},
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertNull(
                "Stale scoped quote must not open payment confirmation modal",
                host.paymentTarget.value,
            )
            assertNull(
                "Stale scoped quote on queue item must be invalidated",
                controller.queue.single().quote,
            )
            assertFalse(
                "quoteState must not transition to Confirming with stale quote",
                controller.quoteState is BatchUploadQuoteState.Confirming,
            )
            assertFalse(
                "quoteState must not remain on stale Quoted state",
                controller.quoteState is BatchUploadQuoteState.Quoted,
            )
            controller.dispose()
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun viewerHostTrimMemoryProtectsActiveBulkUploadBatchDirAfterShareConsumption() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_trim_batch_protect_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val controller = BulkUploadController(
            host = host,
            ctx = app,
            scope = scope,
            audioTranscoder = stubAudioTranscoder,
            minFreeSpaceBytes = 0L,
        )
        val stagingRoot = File(app.cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val activeBatchDir = File(stagingRoot, "batch_active_${System.nanoTime()}").apply { val _ = mkdirs() }
        val activeBatchFile = writeTempTextFile(activeBatchDir, "shared_1.txt", "Keep me")
        val staleBatchDir = File(stagingRoot, "batch_stale_${System.nanoTime()}").apply { val _ = mkdirs() }
        val staleBatchFile = writeTempTextFile(staleBatchDir, "stale_1.txt", "Sweep me")
        val stagingWatch = FileSystems.getDefault().newWatchService()
        val _ = stagingRoot.toPath().register(stagingWatch, StandardWatchEventKinds.ENTRY_DELETE)
        try {
            // PendingInboundUpload has already been consumed (null), only controller holds batchDirPath.
            assertNull(host.pendingInboundUpload.value)
            controller.batchDirPath = activeBatchDir.absolutePath
            assertEquals(activeBatchDir.absolutePath, host.activeBulkUploadBatchDirPath)

            host.trimMemory(MemoryTrimTier.NORMAL)

            while (staleBatchFile.exists()) {
                val key = stagingWatch.poll(5, TimeUnit.SECONDS) ?: break
                val _ = key.pollEvents()
                val _ = key.reset()
            }
            assertFalse("Stale inbound share batch must be swept on trimMemory", staleBatchFile.exists())
            assertTrue("Active bulk upload batch file must be protected from trimMemory sweep", activeBatchFile.isFile)
        } finally {
            stagingWatch.close()
            controller.dispose()
            assertNull(host.activeBulkUploadBatchDirPath)
            scope.cancel()
            val _ = activeBatchDir.deleteRecursively()
            val _ = staleBatchDir.deleteRecursively()
        }
    }

    @Test
    fun rebindingUiCallbacksAfterRecreationDeliversCompletionToNewComposition() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_rebind_callbacks_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tempDir = File(app.cacheDir, "bulk_rebind_inputs_${System.nanoTime()}").apply { val _ = mkdirs() }
        val folderId = UUID.randomUUID()
        val uploadGate = CompletableDeferred<Unit>()
        var staleFinishCalls = 0
        var staleReceiptCalls = 0
        var staleNoticeCalls = 0
        val newFinished = CompletableDeferred<Unit>()
        val newReceipts = mutableListOf<UploadedAssetReceipt>()
        val newNotices = mutableListOf<String?>()
        try {
            val file1 = writeTempTextFile(tempDir, "note_rebind.txt", "Rebind payload")
            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = stubAudioTranscoder,
                minFreeSpaceBytes = 0L,
                confirmUpload = { quote, _ ->
                    uploadGate.await()
                    AssetUploadResult(
                        assetId = UUID.randomUUID(),
                        inventoryItemId = UUID.randomUUID(),
                        folderId = quote.folderId,
                        uploadPrice = quote.uploadPrice,
                    )
                },
                syncFolders = {},
                refreshBalance = {},
            )

            controller.enqueueUris(
                uris = listOf(Uri.fromFile(file1)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("note_rebind.txt"),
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
                uploaderUrl = "https://example.invalid/upload/rebind",
                uploadPrice = 0,
            )
            controller.quoteState = BatchUploadQuoteState.Quoted(
                itemQuotes = mapOf(item.id to quote),
                totalPriceLinden = 0,
                compatibleCount = 1,
            )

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
                onFinishUploading = { staleFinishCalls++ },
                onStatusNotice = { staleNoticeCalls++ },
                onClearUploadError = {},
                onReceiptAdded = { staleReceiptCalls++ },
            )
            val payment = host.paymentTarget.value as? PaymentTarget.BulkAssetUploadFee
            assertNotNull(payment)
            payment!!.onConfirmUpload()

            // Simulate Activity recreation rebinding callbacks while upload is in flight.
            controller.bindUiCallbacks(
                BulkUploadUiCallbacks(
                    onFinishUploading = { val _ = newFinished.complete(Unit) },
                    onStatusNotice = { val _ = newNotices.add(it) },
                    onReceiptAdded = { val _ = newReceipts.add(it) },
                ),
            )
            val _ = uploadGate.complete(Unit)

            withTimeout(5_000L) { newFinished.await() }
            assertEquals("Stale finish callback must not run after rebind", 0, staleFinishCalls)
            assertEquals("Stale receipt callback must not run after rebind", 0, staleReceiptCalls)
            assertEquals("Stale notice callback must not run after rebind", 0, staleNoticeCalls)
            assertEquals("New composition must receive uploaded receipt", 1, newReceipts.size)
            assertTrue("New composition must receive completion notice", newNotices.any { !it.isNullOrBlank() })
            controller.dispose()
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun activityRecreationPreservesBulkQueueSpoolBatchAndMultiPickerRoutingWhileExitDisposes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_activity_recreation_test")
        val stagingRoot = File(app.cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val stagedBatchDir = File(stagingRoot, "batch_recreate_${System.nanoTime()}").apply { val _ = mkdirs() }
        val extraTempDir = File(app.cacheDir, "bulk_recreate_extra_${System.nanoTime()}").apply { val _ = mkdirs() }
        val firstActivityController = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        var secondActivityController: org.robolectric.android.controller.ActivityController<ComponentActivity>? = null
        try {
            val file1 = writeTempTextFile(stagedBatchDir, "shared_one.txt", "First staged body")
            val file2 = writeTempTextFile(stagedBatchDir, "shared_two.txt", "Second staged body")
            val file3 = writeTempTextFile(extraTempDir, "added_after_recreate.txt", "Third body")

            firstActivityController.get().setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AssetUploadScreen(host = host)
                }
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val controllerBefore = requireNotNull(BulkUploadControllerStore.peek(host))
            controllerBefore.batchDirPath = stagedBatchDir.absolutePath
            controllerBefore.enqueueUris(
                uris = listOf(Uri.fromFile(file1), Uri.fromFile(file2)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("shared_one.txt", "shared_two.txt"),
                stagedPaths = listOf(file1.absolutePath, file2.absolutePath),
            )
            awaitNotPreparing(controllerBefore)

            controllerBefore.renameItem(controllerBefore.queue[0].id, "CustomRenamedOne")
            controllerBefore.toggleSkipItem(controllerBefore.queue[1].id)

            val spoolDirBefore = requireNotNull(controllerBefore.spoolDirPath)
            val firstSpoolPath = requireNotNull(controllerBefore.queue[0].spooledPayloadPath)
            assertTrue(File(spoolDirBefore).isDirectory)
            assertTrue(File(firstSpoolPath).isFile)
            assertEquals(stagedBatchDir.absolutePath, host.activeBulkUploadBatchDirPath)

            // Simulate background Activity destruction (non-finishing stop + destroy).
            val _ = firstActivityController.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            // Retained controller, queue customizations, spool files, and staged batch files must survive.
            val retainedAfterDestroy = BulkUploadControllerStore.peek(host)
            assertSame("Controller must survive non-finishing Activity destruction", controllerBefore, retainedAfterDestroy)
            assertTrue("Retained scope must remain active across recreation", controllerBefore.isScopeActive)
            assertEquals(2, controllerBefore.queue.size)
            assertEquals("CustomRenamedOne", controllerBefore.queue[0].assetName)
            assertTrue(controllerBefore.queue[1].userSkipped)
            assertTrue("Spool dir must survive Activity destruction", File(spoolDirBefore).isDirectory)
            assertTrue("Spooled payload must survive Activity destruction", File(firstSpoolPath).isFile)
            assertTrue("Staged batch dir must survive Activity destruction", stagedBatchDir.isDirectory)
            assertTrue("Staged batch file must survive Activity destruction", file1.isFile)
            assertEquals(stagedBatchDir.absolutePath, host.activeBulkUploadBatchDirPath)

            // Mount recreated Activity with AssetUploadScreen and verify multi-picker routing stays in bulk mode.
            var showUploadScreen by mutableStateOf(true)
            secondActivityController = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            secondActivityController.get().setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showUploadScreen) {
                        AssetUploadScreen(host = host)
                    }
                }
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val controllerAfter = requireNotNull(BulkUploadControllerStore.peek(host))
            assertSame("Recreated AssetUploadScreen must reattach to retained controller", controllerBefore, controllerAfter)
            assertFalse(
                "Non-empty queue keeps single-file picker additions in bulk mode",
                controllerAfter.queue.isEmpty(),
            )

            // Adding a single file after recreation appends to the existing bulk queue.
            controllerAfter.enqueueUris(
                uris = listOf(Uri.fromFile(file3)),
                preferredKind = null,
                bvhOptions = BvhEncodeOptions(),
                displayNames = listOf("added_after_recreate.txt"),
            )
            awaitNotPreparing(controllerAfter)
            assertEquals(3, controllerAfter.queue.size)
            assertEquals("CustomRenamedOne", controllerAfter.queue[0].assetName)
            assertEquals("added_after_recreate", controllerAfter.queue[2].assetName)

            // Explicit screen exit while Activity is RESUMED must dispose and delete disk directories.
            showUploadScreen = false
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertNull("Explicit screen exit must evict controller from store", BulkUploadControllerStore.peek(host))
            assertFalse("Explicit screen exit must cancel retained scope", controllerAfter.isScopeActive)
            assertTrue("Explicit screen exit must clear queue", controllerAfter.queue.isEmpty())
            assertNull(host.activeBulkUploadSpoolDirPath)
            assertNull(host.activeBulkUploadBatchDirPath)
            assertFalse("Explicit screen exit must delete spool dir", File(spoolDirBefore).exists())
            assertFalse("Explicit screen exit must delete staged batch dir", stagedBatchDir.exists())
        } finally {
            BulkUploadControllerStore.peek(host)?.let { BulkUploadControllerStore.dispose(host, it) }
            val _ = secondActivityController?.destroy()
            val _ = stagedBatchDir.deleteRecursively()
            val _ = extraTempDir.deleteRecursively()
        }
    }

    private fun sampleSoundChunk(
        index: Int,
        totalChunks: Int,
        suggestedName: String,
    ): SplitSoundChunk {
        val pcm = ShortArray(4_410) { i -> ((i * 17) % 1000).toShort() }
        val wav = MicPcmCaptureBuffer.encodePcm16MonoToWav(pcm, sampleRateHz = 44_100)
        return SplitSoundChunk(
            plan = SoundChunkPlan(
                index = index,
                totalChunks = totalChunks,
                startSample = index * pcm.size,
                endSample = (index + 1) * pcm.size,
                durationSec = 0.1f,
                suggestedName = suggestedName,
            ),
            pcm16Mono = pcm,
            wavBytes = wav,
        )
    }

    @Test
    fun enqueueSoundChunksTranscodesInMemoryToSpoolWithoutStagingWavFilesAndEnforcesCaps() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_sound_chunks_spool_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val legacyDir = File(app.cacheDir, BulkUploadSpooler.LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME)
        val _ = legacyDir.deleteRecursively()
        try {
            val transcodedPayloads = listOf(
                ByteArray(64) { 0x41 },
                ByteArray(64) { 0x42 },
                ByteArray(64) { 0x43 },
            )
            val transcoder = object : AudioUploadTranscoder {
                override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult {
                    val idx = when {
                        fileName.contains("part_01") -> 0
                        fileName.contains("part_02") -> 1
                        else -> 2
                    }
                    return TranscodedAudioResult(
                        oggVorbisBytes = transcodedPayloads[idx],
                        sampleRateHz = 44_100,
                        channels = 1,
                        durationSec = 0.1f,
                        wasAlreadyOgg = false,
                    )
                }
            }
            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = transcoder,
                maxQueueItems = 3,
                maxSpoolBytes = 128L,
                minFreeSpaceBytes = 0L,
                usableSpaceProvider = { 10L * 1024L * 1024L },
            )
            val chunks = listOf(
                sampleSoundChunk(0, 4, "studio_part_01.wav"),
                sampleSoundChunk(1, 4, "studio_part_02.wav"),
                sampleSoundChunk(2, 4, "studio_part_03.wav"),
                sampleSoundChunk(3, 4, "studio_part_04.wav"),
            )

            controller.enqueueSoundChunks(chunks = chunks)
            awaitNotPreparing(controller)

            assertFalse("Sound Studio chunks must not create legacy sound_studio_chunks dir", legacyDir.exists())
            assertEquals(4, controller.queue.size)

            val first = controller.queue[0]
            val second = controller.queue[1]
            val third = controller.queue[2]
            val fourth = controller.queue[3]

            assertEquals(BulkUploadItemStatus.READY, first.status)
            assertEquals(UploadAssetKind.SOUND, first.kind)
            assertNull("Sound chunks must not retain stagedFilePath", first.stagedFilePath)
            assertNull("Spooled sound chunk must not retain in-memory payloadBytes", first.payloadBytes)
            assertNotNull(first.spooledPayloadPath)
            assertEquals(64L, first.encodedByteSize)
            assertTrue(
                "Spooled payload must match transcoded Vorbis bytes",
                BulkUploadSpooler.readPayload(first.spooledPayloadPath!!).contentEquals(transcodedPayloads[0]),
            )

            assertEquals(BulkUploadItemStatus.READY, second.status)
            assertNull(second.stagedFilePath)
            assertNotNull(second.spooledPayloadPath)
            assertEquals(64L, second.encodedByteSize)

            // 3rd chunk exceeds maxSpoolBytes (128L) -> marked SKIPPED while earlier READY chunks stay intact.
            assertEquals(BulkUploadItemStatus.SKIPPED, third.status)
            assertNotNull(third.skipReason)
            assertNull(third.spooledPayloadPath)

            // 4th chunk exceeds maxQueueItems (3) -> marked SKIPPED immediately.
            assertEquals(BulkUploadItemStatus.SKIPPED, fourth.status)
            assertNotNull(fourth.skipReason)
            assertNull(fourth.spooledPayloadPath)

            val spoolDirPath = requireNotNull(controller.spoolDirPath)
            assertTrue(File(spoolDirPath).isDirectory)

            controller.dispose()
            assertFalse("Dispose must delete active spool directory", File(spoolDirPath).exists())
            assertFalse("No legacy sound_studio_chunks dir may exist after dispose", legacyDir.exists())
        } finally {
            scope.cancel()
            val _ = legacyDir.deleteRecursively()
        }
    }

    @Test
    fun enqueueSoundChunksHandlesLowFreeSpaceAndTranscodeFailurePerChunk() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_sound_chunks_errors_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val legacyDir = File(app.cacheDir, BulkUploadSpooler.LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME)
        val _ = legacyDir.deleteRecursively()
        try {
            var freeSpaceBytes = 10L * 1024L * 1024L
            val transcoder = object : AudioUploadTranscoder {
                override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult {
                    if (fileName.contains("fail")) {
                        throw IllegalStateException("Simulated Vorbis encoder failure")
                    }
                    if (fileName.contains("lowspace")) {
                        freeSpaceBytes = 16L
                    }
                    return TranscodedAudioResult(
                        oggVorbisBytes = ByteArray(48) { 0x55 },
                        sampleRateHz = 44_100,
                        channels = 1,
                        durationSec = 0.1f,
                        wasAlreadyOgg = false,
                    )
                }
            }
            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = transcoder,
                maxQueueItems = 5,
                maxSpoolBytes = 1024L * 1024L,
                minFreeSpaceBytes = 1024L,
                usableSpaceProvider = { freeSpaceBytes },
            )
            controller.enqueueSoundChunks(
                chunks = listOf(
                    sampleSoundChunk(0, 3, "good_part_01.wav"),
                    sampleSoundChunk(1, 3, "fail_part_02.wav"),
                    sampleSoundChunk(2, 3, "lowspace_part_03.wav"),
                ),
            )
            awaitNotPreparing(controller)

            assertFalse(legacyDir.exists())
            assertEquals(BulkUploadItemStatus.READY, controller.queue[0].status)
            assertNotNull(controller.queue[0].spooledPayloadPath)
            assertEquals(BulkUploadItemStatus.SKIPPED, controller.queue[1].status)
            assertNotNull(controller.queue[1].skipReason)
            assertNull(controller.queue[1].spooledPayloadPath)
            assertEquals(BulkUploadItemStatus.SKIPPED, controller.queue[2].status)
            assertNotNull(controller.queue[2].skipReason)
            assertNull(controller.queue[2].spooledPayloadPath)

            controller.dispose()
        } finally {
            scope.cancel()
            val _ = legacyDir.deleteRecursively()
        }
    }

    @Test
    fun enqueueSoundChunksCancelsInFlightTranscodingOnClearAndDispose() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_sound_chunks_cancel_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val legacyDir = File(app.cacheDir, BulkUploadSpooler.LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME)
        val _ = legacyDir.deleteRecursively()
        try {
            val transcodeStarted = CompletableDeferred<Unit>()
            val transcodeCancelled = CompletableDeferred<Unit>()
            val neverEndingGate = CompletableDeferred<Unit>()
            val blockingTranscoder = object : AudioUploadTranscoder {
                override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult {
                    val _ = transcodeStarted.complete(Unit)
                    try {
                        neverEndingGate.await()
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        val _ = transcodeCancelled.complete(Unit)
                        throw ce
                    }
                    return TranscodedAudioResult(
                        oggVorbisBytes = ByteArray(32) { 0x11 },
                        sampleRateHz = 44_100,
                        channels = 1,
                        durationSec = 0.1f,
                        wasAlreadyOgg = false,
                    )
                }
            }
            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = blockingTranscoder,
                minFreeSpaceBytes = 0L,
                usableSpaceProvider = { 10L * 1024L * 1024L },
            )
            controller.enqueueSoundChunks(
                chunks = listOf(
                    sampleSoundChunk(0, 2, "cancel_part_01.wav"),
                    sampleSoundChunk(1, 2, "cancel_part_02.wav"),
                ),
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            withTimeout(5_000L) { transcodeStarted.await() }
            assertTrue("Controller must report preparing while sound chunks transcode", controller.preparing)
            val spoolDirPath = requireNotNull(controller.spoolDirPath)

            controller.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            withTimeout(5_000L) { transcodeCancelled.await() }

            assertFalse("clear() must reset preparing state", controller.preparing)
            assertTrue("clear() must empty the queue", controller.queue.isEmpty())
            assertFalse("clear() must delete spool dir", File(spoolDirPath).exists())
            assertFalse("No legacy sound_studio_chunks dir may be created", legacyDir.exists())

            controller.dispose()
        } finally {
            scope.cancel()
            val _ = legacyDir.deleteRecursively()
        }
    }

    @Test
    fun enqueueStagedSoundChunksProtectsActiveFilesAndCleansOnOverflowRemoveAndDispose() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "bulk_staged_sound_chunks_test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val stagingRoot = SoundStudioChunkStager.stagingDir(app.cacheDir)
        val _ = stagingRoot.deleteRecursively()
        val stagedFiles = mutableListOf<File>()
        try {
            val transcoder = object : AudioUploadTranscoder {
                override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult = TranscodedAudioResult(
                    oggVorbisBytes = ByteArray(64) { 0x33 },
                    sampleRateHz = 44_100,
                    channels = 1,
                    durationSec = 0.1f,
                    wasAlreadyOgg = false,
                )
            }
            val controller = BulkUploadController(
                host = host,
                ctx = app,
                scope = scope,
                audioTranscoder = transcoder,
                maxQueueItems = 2,
                maxSpoolBytes = 1024L * 1024L,
                minFreeSpaceBytes = 0L,
                usableSpaceProvider = { 10L * 1024L * 1024L },
            )
            val wavBytes = MicPcmCaptureBuffer.encodePcm16MonoToWav(ShortArray(4410) { 1000 })
            val chunks = (0 until 3).map { idx ->
                val name = "staged_part_0${idx + 1}"
                val file = SoundStudioChunkStager.stageChunk(
                    cacheDir = app.cacheDir,
                    suggestedName = "$name.wav",
                    wavBytes = wavBytes,
                )
                val _ = stagedFiles.add(file)
                StagedWavSoundChunk(
                    plan = SoundChunkPlan(
                        index = idx,
                        totalChunks = 3,
                        startSample = idx * 4410,
                        endSample = (idx + 1) * 4410,
                        durationSec = 0.1f,
                        suggestedName = name,
                    ),
                    filePath = file.absolutePath,
                    fileSizeBytes = file.length(),
                )
            }

            controller.enqueueSoundChunks(chunks = chunks, bvhOptions = BvhEncodeOptions())
            awaitNotPreparing(controller)

            // 3rd chunk exceeded maxQueueItems=2 so its staged WAV was deleted immediately.
            assertTrue("First active staged WAV must remain protected", stagedFiles[0].isFile)
            assertTrue("Second active staged WAV must remain protected", stagedFiles[1].isFile)
            assertFalse("Overflow staged WAV must be deleted immediately", stagedFiles[2].exists())

            // Sweeps and low-disk reclamation must not delete active queued chunks.
            assertEquals(0, SoundStudioChunkStager.cleanupStaleFiles(app.cacheDir))
            assertEquals(0, SoundStudioChunkStager.reclaimStaleBytes(app.cacheDir, Long.MAX_VALUE).filesRemoved)
            assertTrue(stagedFiles[0].isFile)
            assertTrue(stagedFiles[1].isFile)

            // Removing item 0 deletes its staged WAV while keeping item 1 protected.
            controller.removeItem(controller.queue[0].id)
            assertFalse("Removed item staged WAV must be deleted", stagedFiles[0].exists())
            assertTrue("Remaining active item staged WAV must stay protected", stagedFiles[1].isFile)

            // Disposing controller deletes remaining staged WAVs and leaves staging clean.
            controller.dispose()
            assertFalse("Disposed item staged WAV must be deleted", stagedFiles[1].exists())
            assertEquals(0L, SoundStudioChunkStager.stagedBytesUsed(app.cacheDir))
        } finally {
            stagedFiles.forEach { file -> val _ = SoundStudioChunkStager.deleteStagedFile(file.absolutePath) }
            scope.cancel()
            val _ = stagingRoot.deleteRecursively()
        }
    }
}

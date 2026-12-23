package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.StandardWatchEventKinds
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class BulkUploadSpoolAndTrimRobolectricTest {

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
}

package app.linkpoint.viewer.data

import app.linkpoint.core.model.OutfitActionResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class OfflineOutboxSyncCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun partialFailureRemovesSucceededItemsRetainsFailedAndRetriesWithoutDuplicating() = runTest {
        val rootDir = File(tempFolder.root, "sync_partial")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val scope = "agni_alice"
        val peerId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()

        val imItem = (store.enqueueImReply(scope, peerId, "Bob", "Hey Bob") as OfflineOutboxResult.Ok).value
        val noteItem = (store.enqueueNotecardDraft(scope, "Notes", "Desc", "Body text") as OfflineOutboxResult.Ok).value
        val outfitItem = (store.enqueueOutfitEquip(scope, outfitId, "Casual", replace = true) as OfflineOutboxResult.Ok).value

        val executedLog = mutableListOf<String>()
        var failNotecard = true

        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) {
                executedLog += "im:$messageBody"
            }

            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                executedLog += "note:$title"
                if (failNotecard) {
                    throw IOException("Simulator timed out uploading notecard")
                }
            }

            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult {
                executedLog += "outfit:$folderId:$replace"
                return OutfitActionResult.Success(itemCount = 5)
            }
        }

        val coordinator = OfflineOutboxSyncCoordinator(store, gateway)
        val firstReport = coordinator.syncApproved(
            accountScope = scope,
            approvedIds = setOf(imItem.id, noteItem.id, outfitItem.id),
        )

        assertEquals(2, firstReport.succeededCount)
        assertEquals(1, firstReport.failedCount)
        assertEquals(0, firstReport.skippedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.NETWORK_ERROR), firstReport.failureCodes)
        assertEquals(listOf("im:Hey Bob", "note:Notes", "outfit:$outfitId:true"), executedLog)

        // Only the failed notecard remains in FAILED state with a typed failure code and no raw exception text.
        val remaining = store.loadItems(scope)
        assertEquals(1, remaining.size)
        assertEquals(noteItem.id, remaining[0].id)
        assertEquals(OfflineOutboxItemStatus.FAILED, remaining[0].status)
        assertNull(remaining[0].lastError)
        assertEquals(OfflineOutboxSyncFailureCode.NETWORK_ERROR, remaining[0].lastErrorCode)

        // Retry after connection stabilizes -> only the failed notecard runs, zero duplicate IM/outfit sends.
        failNotecard = false
        val retryReport = coordinator.syncApproved(
            accountScope = scope,
            approvedIds = setOf(noteItem.id),
        )
        assertEquals(1, retryReport.succeededCount)
        assertEquals(0, retryReport.failedCount)
        assertEquals(listOf("im:Hey Bob", "note:Notes", "outfit:$outfitId:true", "note:Notes"), executedLog)
        assertTrue(store.loadItems(scope).isEmpty())
    }

    @Test
    fun mapsGatewayExceptionsAndOutfitFailuresToTypedCodesWithoutRawExceptionMessages() = runTest {
        val rootDir = File(tempFolder.root, "sync_typed_errors")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val scope = "agni_alice"
        val peerId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()

        val imItem = (store.enqueueImReply(scope, peerId, "Bob", "Ping") as OfflineOutboxResult.Ok).value
        val noteItem = (store.enqueueNotecardDraft(scope, "Notes", "", "Body") as OfflineOutboxResult.Ok).value
        val outfitItem = (store.enqueueOutfitEquip(scope, outfitId, "Locked", replace = true) as OfflineOutboxResult.Ok).value

        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): Unit = throw SocketTimeoutException("java.net.SocketTimeoutException: raw socket detail")

            override suspend fun createNotecard(title: String, description: String, bodyText: String): Unit = throw OfflineOutboxSyncException(OfflineOutboxSyncFailureCode.INVENTORY_NOT_READY)

            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.BlockedByRlva("raw internal rlva detail")
        }

        val coordinator = OfflineOutboxSyncCoordinator(store, gateway)
        val report = coordinator.syncApproved(scope, setOf(imItem.id, noteItem.id, outfitItem.id))

        assertEquals(0, report.succeededCount)
        assertEquals(3, report.failedCount)
        assertEquals(
            listOf(
                OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT,
                OfflineOutboxSyncFailureCode.INVENTORY_NOT_READY,
                OfflineOutboxSyncFailureCode.OUTFIT_BLOCKED_BY_RLVA,
            ),
            report.failureCodes,
        )
        val itemsById = store.loadItems(scope).associateBy { it.id }
        assertEquals(OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT, itemsById[imItem.id]?.lastErrorCode)
        assertNull(itemsById[imItem.id]?.lastError)
        assertEquals(OfflineOutboxSyncFailureCode.INVENTORY_NOT_READY, itemsById[noteItem.id]?.lastErrorCode)
        assertNull(itemsById[noteItem.id]?.lastError)
        assertEquals(OfflineOutboxSyncFailureCode.OUTFIT_BLOCKED_BY_RLVA, itemsById[outfitItem.id]?.lastErrorCode)
        assertNull(itemsById[outfitItem.id]?.lastError)
    }

    @Test
    fun refusesToSyncWhenConnectedAccountScopeMismatches() = runTest {
        val rootDir = File(tempFolder.root, "sync_scope_guard")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val mainScope = "agni_main"
        val altScope = "agni_alt"

        val item = (store.enqueueNotecardDraft(mainScope, "Main Only", "", "Secret") as OfflineOutboxResult.Ok).value
        var calls = 0
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = altScope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) {
                calls++
            }

            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                calls++
            }

            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult {
                calls++
                return OutfitActionResult.Success()
            }
        }

        val coordinator = OfflineOutboxSyncCoordinator(store, gateway)
        val report = coordinator.syncApproved(mainScope, setOf(item.id))

        assertEquals(0, calls)
        assertEquals(0, report.succeededCount)
        assertEquals(1, report.skippedCount)
        assertEquals(1, store.loadItems(mainScope).size)
    }

    @Test
    fun deferredStudioBuildSyncMapsFeeApprovalConflictAndRemovesOnSuccess() = runTest {
        val baseDir = tempFolder.newFolder("sync_studio_build_dir")
        val rootDir = File(baseDir, "offline_outbox")
        val stagedDir = File(baseDir, OfflineOutboxStore.STAGED_BUILDS_DIR_NAME)
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() }, stagedBuildsDir = stagedDir)
        val scope = "agni_builder"
        val accountStagedDir = File(stagedDir, OfflineOutboxStore.stagedBuildAccountDirName(scope)).apply {
            val _ = mkdirs()
        }
        val stagedPfs = File(accountStagedDir, "proj-bridge_1.pfs").apply {
            writeBytes(ByteArray(512) { 0x2A })
        }

        val item = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-bridge",
                projectName = "Bridge",
                pfsFilePath = stagedPfs.absolutePath,
                targetRegionName = "Sandbox",
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 0,
            ) as OfflineOutboxResult.Ok
            ).value

        var nextResult: StudioBuildSyncGatewayResult =
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED)
        val receivedPayloads = mutableListOf<OfflineOutboxPayload.DeferredStudioBuildSync>()
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) {}
            override suspend fun createNotecard(title: String, description: String, bodyText: String) {}
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(
                payload: OfflineOutboxPayload.DeferredStudioBuildSync,
            ): StudioBuildSyncGatewayResult {
                receivedPayloads += payload
                return nextResult
            }
        }

        val coordinator = OfflineOutboxSyncCoordinator(store, gateway)
        val feeBlockedReport = coordinator.syncApproved(scope, setOf(item.id))
        assertEquals(0, feeBlockedReport.succeededCount)
        assertEquals(1, feeBlockedReport.failedCount)
        assertEquals(
            listOf(OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED),
            feeBlockedReport.failureCodes,
        )
        assertEquals(
            OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
            store.loadItems(scope).single().lastErrorCode,
        )
        assertTrue("Failed sync must preserve staged .pfs for retry", stagedPfs.isFile)

        // After user approves fee cap and retries, sync succeeds, item is removed, and staged .pfs is deleted.
        val _ = store.updateStudioBuildSync(
            accountScope = scope,
            itemId = item.id,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 20,
            conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        nextResult = StudioBuildSyncGatewayResult.Completed
        val retryReport = coordinator.syncApproved(scope, setOf(item.id))
        assertEquals(1, retryReport.succeededCount)
        assertEquals(0, retryReport.failedCount)
        assertEquals(2, receivedPayloads.size)
        assertEquals(20, receivedPayloads.last().approvedUploadFeeLinden)
        assertTrue(store.loadItems(scope).isEmpty())
        assertFalse("Completed sync must delete staged .pfs file", stagedPfs.exists())
        assertFalse("Empty account staging directory must be pruned", accountStagedDir.exists())
    }
}

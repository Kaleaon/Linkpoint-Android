package app.linkpoint.viewer.data

import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.scene.StudioBuildConflictResolution
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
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
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult {
                executedLog += "im:$messageBody"
                return SessionActionResult.Executed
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
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult = throw SocketTimeoutException("java.net.SocketTimeoutException: raw socket detail")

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
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult {
                calls++
                return SessionActionResult.Executed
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
        val rootDir = File(tempFolder.root, "sync_studio_build")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val scope = "agni_builder"
        val stagedFile = store.stageStudioBuild(scope, projectId = "proj-bridge", enqueueId = "sync-1") { out ->
            out.write("bridge-pfs-data".toByteArray())
        }

        val item = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-bridge",
                projectName = "Bridge",
                pfsFilePath = stagedFile.absolutePath,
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
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult = SessionActionResult.Executed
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
        assertTrue("Staged .pfs file must be preserved after a failed sync attempt", stagedFile.isFile)

        // After user approves fee cap and retries, sync succeeds and removes both the item and staged .pfs file.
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
        assertTrue("Staged .pfs file must be deleted once sync succeeds", !stagedFile.exists())
    }

    @Test
    fun deferredStudioBuildSyncPersistsQuotedFeeAndParcelMismatchAndClearsQuoteOnEdit() = runTest {
        val rootDir = File(tempFolder.root, "sync_studio_build_quote_and_parcel")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val scope = "agni_builder"
        val stagedFile = store.stageStudioBuild(scope, projectId = "proj-kiosk", enqueueId = "sync-qp") { out ->
            out.write("kiosk-pfs-data".toByteArray())
        }

        val item = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-kiosk",
                projectName = "Kiosk",
                pfsFilePath = stagedFile.absolutePath,
                targetRegionName = "Ahern",
                targetParcelName = "Welcome Area",
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 10,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.SKIP_CONFLICTS,
            ) as OfflineOutboxResult.Ok
            ).value

        var nextResult: StudioBuildSyncGatewayResult = StudioBuildSyncGatewayResult.Failed(
            code = OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
            quotedUploadFeeLinden = 70,
        )
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) {}
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(
                payload: OfflineOutboxPayload.DeferredStudioBuildSync,
            ): StudioBuildSyncGatewayResult = nextResult
        }

        val coordinator = OfflineOutboxSyncCoordinator(store, gateway)

        // 1. Fee approval required persists quoted L$ amount on the failed item.
        val feeReport = coordinator.syncApproved(scope, setOf(item.id))
        assertEquals(1, feeReport.failedCount)
        val failedFeeItem = store.loadItems(scope).single()
        assertEquals(OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED, failedFeeItem.lastErrorCode)
        assertEquals(70, failedFeeItem.lastQuotedUploadFeeLinden)

        // 2. Updating the fee clears the stale quote.
        val updated = (
            store.updateStudioBuildSync(
                accountScope = scope,
                itemId = item.id,
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 70,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.SKIP_CONFLICTS,
                targetRegionName = "Ahern",
            ) as OfflineOutboxResult.Ok
            ).value
        assertEquals(null, updated.lastQuotedUploadFeeLinden)

        // 3. Parcel mismatch persists BUILD_PARCEL_MISMATCH without a quoted fee and keeps .pfs on disk.
        nextResult = StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_PARCEL_MISMATCH)
        val parcelReport = coordinator.syncApproved(scope, setOf(item.id))
        assertEquals(listOf(OfflineOutboxSyncFailureCode.BUILD_PARCEL_MISMATCH), parcelReport.failureCodes)
        val failedParcelItem = store.loadItems(scope).single()
        assertEquals(OfflineOutboxSyncFailureCode.BUILD_PARCEL_MISMATCH, failedParcelItem.lastErrorCode)
        assertEquals(null, failedParcelItem.lastQuotedUploadFeeLinden)
        assertTrue(stagedFile.isFile)
    }

    @Test
    fun editedFeeCapAndRemovedItemsRequireFreshApprovalAfterEarlierItemSuspends() = runTest {
        val key = newAesKey()
        val store = OfflineOutboxStore(File(tempFolder.root, "stale_approval"), keyProvider = { key })
        val scope = "agni_builder"
        val first = (store.enqueueImReply(scope, UUID.randomUUID(), "Peer", "First") as OfflineOutboxResult.Ok).value
        val staged = store.stageStudioBuild(scope, "project") { it.write(byteArrayOf(1, 2, 3)) }
        val build = (
            store.enqueueStudioBuildSync(
                scope,
                "project",
                "Build",
                staged.absolutePath,
                targetRegionName = "Original",
                approvedUploadFeeLinden = 100,
            ) as OfflineOutboxResult.Ok
            ).value
        val removed = (store.enqueueNotecardDraft(scope, "Removed", bodyText = "Do not send") as OfflineOutboxResult.Ok).value
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val builds = mutableListOf<OfflineOutboxPayload.DeferredStudioBuildSync>()
        var notecards = 0
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected() = true
            override fun currentAccountScope() = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult {
                val _ = entered.complete(Unit)
                resume.await()
                return SessionActionResult.Executed
            }
            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                notecards++
            }
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean) = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(payload: OfflineOutboxPayload.DeferredStudioBuildSync): StudioBuildSyncGatewayResult {
                builds += payload
                return StudioBuildSyncGatewayResult.Completed
            }
        }
        val syncing = async { OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(first.id, build.id, removed.id)) }
        entered.await()
        val edited = store.updateStudioBuildSync(scope, build.id, true, 0, StudioBuildConflictResolution.PAUSE_ON_CONFLICT, "Revised")
        assertTrue(edited is OfflineOutboxResult.Ok)
        assertTrue(store.removeItem(scope, removed.id))
        val _ = resume.complete(Unit)
        val report = syncing.await()
        assertTrue("Changed fee/region must not be submitted: $builds", builds.isEmpty())
        assertEquals(0, notecards)
        assertEquals(1, report.succeededCount)
        assertEquals(2, report.skippedCount)
        val retained = store.loadItems(scope).single()
        assertEquals(build.id, retained.id)
        assertEquals(0, (retained.payload as OfflineOutboxPayload.DeferredStudioBuildSync).approvedUploadFeeLinden)
        assertEquals("Revised", retained.payload.targetRegionName)
        assertTrue(staged.isFile)
    }

    @Test
    fun concurrentSyncCannotClaimSameBuildTwice() = runTest {
        val key = newAesKey()
        val store = OfflineOutboxStore(File(tempFolder.root, "duplicate_claim"), keyProvider = { key })
        val scope = "agni_builder"
        val staged = store.stageStudioBuild(scope, "p") { it.write(byteArrayOf(1)) }
        val build = (store.enqueueStudioBuildSync(scope, "p", "Build", staged.absolutePath, approvedUploadFeeLinden = 10) as OfflineOutboxResult.Ok).value
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var calls = 0
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected() = true
            override fun currentAccountScope() = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) = Unit
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean) = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(payload: OfflineOutboxPayload.DeferredStudioBuildSync): StudioBuildSyncGatewayResult {
                calls++
                if (calls == 1) {
                    val _ = entered.complete(Unit)
                    resume.await()
                }
                return StudioBuildSyncGatewayResult.Completed
            }
        }
        val first = async { OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(build.id)) }
        entered.await()
        val second = OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(build.id))
        val _ = resume.complete(Unit)
        assertEquals(1, first.await().succeededCount)
        assertEquals(1, calls)
        assertEquals(0, second.succeededCount)
        assertEquals(1, second.skippedCount)
        assertTrue(store.loadItems(scope).isEmpty())
    }

    @Test
    fun claimedBuildRejectsEditDiscardReplacementRecoveryAndQuotaReclaim() = runTest {
        val key = newAesKey()
        val store = OfflineOutboxStore(File(tempFolder.root, "active_claim"), keyProvider = { key })
        val scope = "agni_builder"
        val staged = store.stageStudioBuild(scope, "p") { it.write(ByteArray(100) { 7 }) }
        val build = (store.enqueueStudioBuildSync(scope, "p", "Build", staged.absolutePath, approvedUploadFeeLinden = 20) as OfflineOutboxResult.Ok).value
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected() = true
            override fun currentAccountScope() = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) = Unit
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean) = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(payload: OfflineOutboxPayload.DeferredStudioBuildSync): StudioBuildSyncGatewayResult {
                val _ = entered.complete(Unit)
                resume.await()
                return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED, quotedUploadFeeLinden = 25)
            }
        }
        val first = async { OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(build.id)) }
        entered.await()
        val edit = store.updateStudioBuildSync(scope, build.id, true, 0, StudioBuildConflictResolution.PAUSE_ON_CONFLICT)
        val removed = store.removeItem(scope, build.id)
        val replacement = store.stageStudioBuild(scope, "p") { it.write(byteArrayOf(2)) }
        val replaced = store.enqueueStudioBuildSync(
            scope,
            "p",
            "Replacement",
            replacement.absolutePath,
            approvedUploadFeeLinden = 0,
            replaceExistingItemId = build.id,
        )
        val recovered = store.recoverInterruptedSyncingItems(scope) as OfflineOutboxLoadResult.Ok
        store.updateLimits(100, 1024 * 1024L, maxStagedBuildBytes = 1L)
        val beforeResume = store.loadItems(scope)
        val originalRetained = staged.isFile
        store.updateLimits(100, 1024 * 1024L, maxStagedBuildBytes = 1024 * 1024L)
        val _ = resume.complete(Unit)
        val report = first.await()
        assertTrue(edit is OfflineOutboxResult.Error)
        assertFalse(removed)
        assertTrue(replaced is OfflineOutboxResult.Error)
        assertEquals(listOf(OfflineOutboxItemStatus.SYNCING), recovered.items.map { it.status })
        assertEquals(listOf(build.id), beforeResume.map { it.id })
        assertTrue(originalRetained)
        assertEquals(1, report.failedCount)
        val failed = store.loadItems(scope).single()
        assertEquals(build.id, failed.id)
        assertEquals(25, failed.lastQuotedUploadFeeLinden)
        assertEquals(20, (failed.payload as OfflineOutboxPayload.DeferredStudioBuildSync).approvedUploadFeeLinden)
        assertTrue(staged.isFile)
    }

    @Test
    fun explicitAccountClearBeforeDispatchInvalidatesClaim() = runTest {
        val key = newAesKey()
        val store = OfflineOutboxStore(File(tempFolder.root, "clear_before_gateway"), keyProvider = { key })
        val scope = "agni_builder"
        val item = (store.enqueueNotecardDraft(scope, "Draft", bodyText = "Never send") as OfflineOutboxResult.Ok).value
        var calls = 0
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected() = true
            override fun currentAccountScope() = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult {
                calls++
                return SessionActionResult.Executed
            }
            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                calls++
            }
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult {
                calls++
                return OutfitActionResult.Success()
            }
        }
        val report = OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(item.id)) { items ->
            if (items.any { it.status == OfflineOutboxItemStatus.SYNCING }) {
                val _ = store.clearAccount(scope)
            }
        }
        assertEquals(0, calls)
        assertEquals(0, report.succeededCount)
        assertEquals(1, report.skippedCount)
        assertTrue(store.loadItems(scope).isEmpty())
    }

    @Test
    fun imBlockedByRlvaRemainsFailedWithTypedCodeAndZeroSucceeded() = runTest {
        val rootDir = File(tempFolder.root, "sync_im_rlva_blocked")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val scope = "agni_alice"
        val peerId = UUID.randomUUID()
        val imItem = (store.enqueueImReply(scope, peerId, "Bob", "Blocked IM") as OfflineOutboxResult.Ok).value

        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(
                peerId: UUID,
                messageBody: String,
                peerDisplayName: String,
            ): SessionActionResult = SessionActionResult.BlockedByRlva("Instant messages are restricted by RLVa")

            override suspend fun createNotecard(title: String, description: String, bodyText: String) = Unit
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
        }

        val report = OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(imItem.id))
        assertEquals(0, report.succeededCount)
        assertEquals(1, report.failedCount)
        assertEquals(0, report.skippedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.IM_BLOCKED_BY_RLVA), report.failureCodes)

        val retained = store.loadItems(scope).single()
        assertEquals(imItem.id, retained.id)
        assertEquals(OfflineOutboxItemStatus.FAILED, retained.status)
        assertEquals(OfflineOutboxSyncFailureCode.IM_BLOCKED_BY_RLVA, retained.lastErrorCode)
        assertNull(retained.lastError)
    }

    @Test
    fun studioBuildLinksetWarningsRemainsFailedWithTypedCode() = runTest {
        val rootDir = File(tempFolder.root, "sync_build_linkset_warnings")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val scope = "agni_builder"
        val stagedFile = File(rootDir, "bridge.pfs").apply {
            parentFile?.mkdirs()
            writeText("bridge-pfs")
        }
        val buildItem = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-warn-1",
                projectName = "Bridge Build",
                pfsFilePath = stagedFile.absolutePath,
                targetRegionName = "Ahern",
            ) as OfflineOutboxResult.Ok
            ).value

        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) = Unit
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(
                payload: OfflineOutboxPayload.DeferredStudioBuildSync,
            ): StudioBuildSyncGatewayResult = StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS)
        }

        val report = OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(buildItem.id))
        assertEquals(0, report.succeededCount)
        assertEquals(1, report.failedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS), report.failureCodes)

        val retained = store.loadItems(scope).single()
        assertEquals(buildItem.id, retained.id)
        assertEquals(OfflineOutboxItemStatus.FAILED, retained.status)
        assertEquals(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS, retained.lastErrorCode)
    }

    @Test
    fun batchSyncWithProgressCallbackPerformsZeroPerItemDecryptionsAfterInitialLoad() = runTest {
        val rootDir = File(tempFolder.root, "sync_batch_decrypt_count")
        val key = newAesKey()
        val seedStore = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_batch_perf"
        val peerId = UUID.randomUUID()
        val enqueuedIds = LinkedHashSet<String>()
        val failingTitle = "Failing Note"
        repeat(9) { idx ->
            val item = (seedStore.enqueueImReply(scope, peerId, "Peer", "Message $idx") as OfflineOutboxResult.Ok).value
            val _ = enqueuedIds.add(item.id)
        }
        val failingItem = (seedStore.enqueueNotecardDraft(scope, failingTitle, "", "Trigger failure") as OfflineOutboxResult.Ok).value
        val _ = enqueuedIds.add(failingItem.id)

        // Fresh store with cold cache to include the single initial loadItems decryption.
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        store.resetOutboxDecryptCountForTests()

        var sentIms = 0
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(
                peerId: UUID,
                messageBody: String,
                peerDisplayName: String,
            ): SessionActionResult {
                sentIms++
                return SessionActionResult.Executed
            }

            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                if (title == failingTitle) {
                    throw OfflineOutboxSyncException(OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT)
                }
            }

            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
        }

        val progressSnapshots = ArrayList<List<OfflineOutboxItem>>()
        val report = OfflineOutboxSyncCoordinator(store, gateway).syncApproved(
            accountScope = scope,
            approvedIds = enqueuedIds,
            onProgress = { snapshot -> val _ = progressSnapshots.add(snapshot) },
        )

        assertEquals(9, sentIms)
        assertEquals(9, report.succeededCount)
        assertEquals(1, report.failedCount)
        assertEquals(0, report.skippedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT), report.failureCodes)
        assertEquals(20, progressSnapshots.size)
        assertTrue(progressSnapshots.first().any { it.status == OfflineOutboxItemStatus.SYNCING })
        assertEquals(1, progressSnapshots.last().size)
        assertEquals(OfflineOutboxItemStatus.FAILED, progressSnapshots.last().single().status)
        assertEquals(
            "Batch sync must decrypt outbox.enc only once for the initial load and zero times per item",
            1,
            store.outboxDecryptCountForTests(),
        )

        // Confirm durable encrypted persistence by reading from a brand-new store instance.
        val reloaded = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key }).loadItems(scope)
        assertEquals(1, reloaded.size)
        assertEquals(failingItem.id, reloaded.single().id)
        assertEquals(OfflineOutboxItemStatus.FAILED, reloaded.single().status)
        assertEquals(OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT, reloaded.single().lastErrorCode)
    }

    @Test
    fun explicitGridClearBeforeDispatchInvalidatesClaim() = runTest {
        val key = newAesKey()
        val store = OfflineOutboxStore(File(tempFolder.root, "clear_grid_before_gateway"), keyProvider = { key })
        val scope = "agni_builder"
        val item = (store.enqueueNotecardDraft(scope, "Draft", bodyText = "Never send") as OfflineOutboxResult.Ok).value
        var calls = 0
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected() = true
            override fun currentAccountScope() = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult {
                calls++
                return SessionActionResult.Executed
            }

            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                calls++
            }

            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult {
                calls++
                return OutfitActionResult.Success()
            }
        }
        val report = OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(item.id)) { items ->
            if (items.any { it.status == OfflineOutboxItemStatus.SYNCING }) {
                val _ = store.clearGrid("agni")
            }
        }
        assertEquals(0, calls)
        assertEquals(0, report.succeededCount)
        assertEquals(1, report.skippedCount)
        assertTrue(store.loadItems(scope).isEmpty())
    }

    @Test
    fun failedStudioBuildSyncPersistsReturnedProvenanceAndIsolatedProjectIdForRetry() = runTest {
        val key = newAesKey()
        val rootDir = File(tempFolder.root, "studio_build_provenance_retry")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_builder"
        val stagedFile = store.stageStudioBuild(scope, projectId = "proj-orig", enqueueId = "retry-1") { out ->
            out.write("pfs-bytes".toByteArray())
        }
        val item = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-orig",
                projectName = "Tower",
                pfsFilePath = stagedFile.absolutePath,
                targetRegionName = "Sandbox",
            ) as OfflineOutboxResult.Ok
            ).value

        val receivedPayloads = mutableListOf<OfflineOutboxPayload.DeferredStudioBuildSync>()
        var attempt = 0
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected() = true
            override fun currentAccountScope() = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) = Unit
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean) = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(
                payload: OfflineOutboxPayload.DeferredStudioBuildSync,
            ): StudioBuildSyncGatewayResult {
                receivedPayloads += payload
                attempt++
                return when (attempt) {
                    1 -> StudioBuildSyncGatewayResult.Failed(
                        code = OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS,
                        persistedProjectId = "proj-isolated-1",
                        persistedManifestProvenanceToken = "tok-persisted-1",
                    )

                    2 -> StudioBuildSyncGatewayResult.Failed(
                        code = OfflineOutboxSyncFailureCode.BUILD_IN_PLACE_UPDATE_APPROVAL_REQUIRED,
                        persistedProjectId = "proj-isolated-1",
                        persistedManifestProvenanceToken = "tok-persisted-1",
                    )

                    else -> StudioBuildSyncGatewayResult.Completed
                }
            }
        }

        val coordinator = OfflineOutboxSyncCoordinator(store, gateway)

        // Attempt 1: linkset warnings persist isolated projectId + provenance token onto the failed item.
        val r1 = coordinator.syncApproved(scope, setOf(item.id))
        assertEquals(1, r1.failedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS), r1.failureCodes)
        val afterFirst = store.loadItems(scope).single()
        val afterFirstPayload = afterFirst.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("proj-isolated-1", afterFirstPayload.projectId)
        assertEquals("tok-persisted-1", afterFirstPayload.manifestProvenanceToken)

        // Attempt 2: retry receives the persisted projectId and provenance token, hits in-place approval blocker.
        val r2 = coordinator.syncApproved(scope, setOf(item.id))
        assertEquals(1, r2.failedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.BUILD_IN_PLACE_UPDATE_APPROVAL_REQUIRED), r2.failureCodes)
        assertEquals("proj-isolated-1", receivedPayloads[1].projectId)
        assertEquals("tok-persisted-1", receivedPayloads[1].manifestProvenanceToken)
        assertFalse(receivedPayloads[1].allowInPlaceUpdates)

        // User approves in-place updates without changing region -> provenance token preserved, retry succeeds.
        val _ = store.updateStudioBuildSync(
            accountScope = scope,
            itemId = item.id,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = null,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
            targetRegionName = "Sandbox",
            allowInPlaceUpdates = true,
        )
        val r3 = coordinator.syncApproved(scope, setOf(item.id))
        assertEquals(1, r3.succeededCount)
        assertEquals(0, r3.failedCount)
        assertEquals("proj-isolated-1", receivedPayloads[2].projectId)
        assertEquals("tok-persisted-1", receivedPayloads[2].manifestProvenanceToken)
        assertTrue(receivedPayloads[2].allowInPlaceUpdates)
        assertTrue(store.loadItems(scope).isEmpty())
    }

    @Test
    fun cancelledStudioBuildSyncPersistsReturnedProvenanceWhileReturningItemToPending() = runTest {
        val key = newAesKey()
        val rootDir = File(tempFolder.root, "studio_build_cancel_provenance")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_builder"
        val stagedFile = store.stageStudioBuild(scope, projectId = "proj-cancel", enqueueId = "cancel-1") { out ->
            out.write("pfs-bytes".toByteArray())
        }
        val item = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-cancel",
                projectName = "Cancelled Build",
                pfsFilePath = stagedFile.absolutePath,
            ) as OfflineOutboxResult.Ok
            ).value

        val enteredGateway = CompletableDeferred<Unit>()
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected() = true
            override fun currentAccountScope() = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) = Unit
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean) = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(
                payload: OfflineOutboxPayload.DeferredStudioBuildSync,
            ): StudioBuildSyncGatewayResult {
                val _ = enteredGateway.complete(Unit)
                return try {
                    CompletableDeferred<Unit>().await()
                    StudioBuildSyncGatewayResult.Completed
                } catch (_: kotlinx.coroutines.CancellationException) {
                    StudioBuildSyncGatewayResult.Failed(
                        code = OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED,
                        persistedProjectId = "proj-cancel-isolated",
                        persistedManifestProvenanceToken = "tok-cancel-persisted",
                    )
                }
            }
        }

        val syncJob = async {
            OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(item.id))
        }
        enteredGateway.await()
        syncJob.cancel()
        val _ = runCatching { syncJob.await() }

        val remaining = store.loadItems(scope).single()
        val payload = remaining.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals(OfflineOutboxItemStatus.PENDING, remaining.status)
        assertEquals("proj-cancel-isolated", payload.projectId)
        assertEquals("tok-cancel-persisted", payload.manifestProvenanceToken)
    }
}

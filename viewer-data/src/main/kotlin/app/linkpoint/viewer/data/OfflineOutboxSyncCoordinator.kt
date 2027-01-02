package app.linkpoint.viewer.data

import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionActionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID

enum class OfflineOutboxSyncFailureCode {
    INVALID_RECIPIENT,
    INVALID_OUTFIT_FOLDER,
    NOT_CONNECTED,
    INVENTORY_NOT_READY,
    IM_BLOCKED_BY_RLVA,
    OUTFIT_BLOCKED_BY_RLVA,
    OUTFIT_MANDATORY_BODY_PART,
    OUTFIT_UNSUPPORTED_ITEM,
    OUTFIT_NOT_WORN,
    OUTFIT_EQUIP_FAILED,
    NETWORK_TIMEOUT,
    NETWORK_ERROR,
    BUILD_FILE_UNAVAILABLE,
    BUILD_PREFLIGHT_BLOCKED,
    BUILD_LINKSET_LIMIT_EXCEEDED,
    BUILD_LINKSET_DISTANCE_EXCEEDED,
    BUILD_IN_PLACE_UPDATE_APPROVAL_REQUIRED,
    BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
    BUILD_CONFLICT_DETECTED,
    BUILD_REGION_MISMATCH,
    BUILD_PARCEL_MISMATCH,
    BUILD_LINKSET_WARNINGS,
    BUILD_SYNC_INTERRUPTED,
    SYNC_FAILED,
}

sealed interface StudioBuildSyncGatewayResult {
    data object Completed : StudioBuildSyncGatewayResult

    data class Failed(
        val code: OfflineOutboxSyncFailureCode,
        val detail: String? = null,
        val quotedUploadFeeLinden: Int? = null,
        val persistedProjectId: String? = null,
        val persistedManifestProvenanceToken: String? = null,
    ) : StudioBuildSyncGatewayResult
}

class OfflineOutboxSyncException(
    val code: OfflineOutboxSyncFailureCode,
    cause: Throwable? = null,
    val quotedUploadFeeLinden: Int? = null,
    val persistedProjectId: String? = null,
    val persistedManifestProvenanceToken: String? = null,
) : Exception(code.name, cause)

/**
 * Abstraction over a live connected [app.linkpoint.core.ViewerSession] for executing approved
 * offline outbox actions sequentially.
 */
interface OfflineOutboxSyncGateway {
    fun isConnected(): Boolean
    fun currentAccountScope(): String
    suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult
    suspend fun createNotecard(title: String, description: String, bodyText: String)
    suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult

    suspend fun syncStudioBuild(
        payload: OfflineOutboxPayload.DeferredStudioBuildSync,
    ): StudioBuildSyncGatewayResult = StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.SYNC_FAILED)
}

data class OfflineOutboxSyncReport(
    val succeededCount: Int = 0,
    val failedCount: Int = 0,
    val skippedCount: Int = 0,
    val errors: List<String> = emptyList(),
    val failureCodes: List<OfflineOutboxSyncFailureCode> = emptyList(),
)

/**
 * Executes user-approved [OfflineOutboxItem] entries sequentially on a connected session.
 *
 * Guarantees:
 * - Never sends across account scopes (verifies [OfflineOutboxSyncGateway.currentAccountScope]
 *   matches [accountScope] before every item).
 * - Claims the exact approved batch snapshot durably before executing it. Changed, missing, or already
 *   active records require a fresh review instead of sending an older payload.
 * - Correlates terminal status/removal to the same claim. Remote outcomes lost during process
 *   interruption still require explicit user review; the store cannot provide network idempotency.
 */
class OfflineOutboxSyncCoordinator(
    private val store: OfflineOutboxStore,
    private val gateway: OfflineOutboxSyncGateway,
) {
    suspend fun syncApproved(
        accountScope: String,
        approvedIds: Set<String>,
        onProgress: ((List<OfflineOutboxItem>) -> Unit)? = null,
    ): OfflineOutboxSyncReport {
        val cleanScope = OfflineOutboxStore.sanitizeScope(accountScope)
        if (cleanScope.isEmpty() || approvedIds.isEmpty()) {
            return OfflineOutboxSyncReport()
        }
        val items = store.loadItems(cleanScope).filter { it.id in approvedIds }
        if (items.isEmpty()) {
            return OfflineOutboxSyncReport()
        }

        var succeeded = 0
        var failed = 0
        var skipped = 0
        val failureCodes = ArrayList<OfflineOutboxSyncFailureCode>()

        for ((index, item) in items.withIndex()) {
            if (!gateway.isConnected() || OfflineOutboxStore.sanitizeScope(gateway.currentAccountScope()) != cleanScope) {
                skipped += items.size - index
                break
            }

            val claimResult = store.claimForSync(cleanScope, item)
            val claim = claimResult.claim
            if (claim == null) {
                skipped++
                onProgress?.invoke(claimResult.snapshot ?: store.loadItems(cleanScope))
                continue
            }

            var postMutationSnapshot: List<OfflineOutboxItem>? = null
            var claimFinishedOnCancel = false
            try {
                onProgress?.invoke(claim.snapshotAfterClaim)
                // Progress callbacks and durable claims can race a session/account change.
                if (!gateway.isConnected() || OfflineOutboxStore.sanitizeScope(gateway.currentAccountScope()) != cleanScope) {
                    val _ = store.finishSyncClaim(claim, OfflineOutboxItemStatus.PENDING)
                    skipped += items.size - index
                    break
                }
                // Explicit account clearing or a failed reread after a progress callback must
                // not authorize a gateway call for a claim that is no longer on disk.
                if (!store.isCurrentSyncClaim(claim)) {
                    skipped++
                    continue
                }
                when (val payload = claim.item.payload) {
                    is OfflineOutboxPayload.QueuedImReply -> {
                        val peerUuid = payload.peerUuidOrNull()
                            ?: throw OfflineOutboxSyncException(OfflineOutboxSyncFailureCode.INVALID_RECIPIENT)
                        val result = gateway.sendInstantMessage(
                            peerId = peerUuid,
                            messageBody = payload.messageBody,
                            peerDisplayName = payload.peerDisplayName,
                        )
                        when (result) {
                            SessionActionResult.Executed -> Unit

                            is SessionActionResult.BlockedByRlva -> throw OfflineOutboxSyncException(
                                OfflineOutboxSyncFailureCode.IM_BLOCKED_BY_RLVA,
                            )

                            is SessionActionResult.Skipped -> throw OfflineOutboxSyncException(
                                OfflineOutboxSyncFailureCode.SYNC_FAILED,
                            )
                        }
                    }

                    is OfflineOutboxPayload.OfflineNotecardDraft -> {
                        gateway.createNotecard(
                            title = payload.title,
                            description = payload.description,
                            bodyText = payload.bodyText,
                        )
                    }

                    is OfflineOutboxPayload.DeferredOutfitEquip -> {
                        val folderUuid = payload.folderUuidOrNull()
                            ?: throw OfflineOutboxSyncException(OfflineOutboxSyncFailureCode.INVALID_OUTFIT_FOLDER)
                        val result = gateway.wearOutfitFolder(
                            folderId = folderUuid,
                            replace = payload.replace,
                        )
                        if (!result.isSuccess) {
                            throw OfflineOutboxSyncException(classifyOutfitFailure(result))
                        }
                    }

                    is OfflineOutboxPayload.DeferredStudioBuildSync -> {
                        val result = gateway.syncStudioBuild(payload)
                        if (result is StudioBuildSyncGatewayResult.Failed) {
                            if (!currentCoroutineContext().isActive) {
                                val cancelSnapshot = store.finishSyncClaim(
                                    claim = claim,
                                    status = OfflineOutboxItemStatus.PENDING,
                                    persistedProjectId = result.persistedProjectId,
                                    persistedManifestProvenanceToken = result.persistedManifestProvenanceToken,
                                ).snapshot
                                claimFinishedOnCancel = true
                                onProgress?.invoke(cancelSnapshot ?: store.loadItems(cleanScope))
                                currentCoroutineContext().ensureActive()
                            }
                            throw OfflineOutboxSyncException(
                                code = result.code,
                                quotedUploadFeeLinden = result.quotedUploadFeeLinden,
                                persistedProjectId = result.persistedProjectId,
                                persistedManifestProvenanceToken = result.persistedManifestProvenanceToken,
                            )
                        }
                    }
                }
                postMutationSnapshot = store.removeSyncClaim(claim).snapshot
                succeeded++
            } catch (e: CancellationException) {
                if (!claimFinishedOnCancel) {
                    val cancelSnapshot = store.finishSyncClaim(claim, OfflineOutboxItemStatus.PENDING).snapshot
                    onProgress?.invoke(cancelSnapshot ?: store.loadItems(cleanScope))
                }
                throw e
            } catch (e: Exception) {
                val syncException = e as? OfflineOutboxSyncException
                val failureCode = classifyException(e, claim.item.payload)
                val quotedFee = syncException?.quotedUploadFeeLinden?.takeIf { it > 0 }
                postMutationSnapshot = store.finishSyncClaim(
                    claim = claim,
                    status = OfflineOutboxItemStatus.FAILED,
                    lastErrorCode = failureCode,
                    lastQuotedUploadFeeLinden = quotedFee,
                    persistedProjectId = syncException?.persistedProjectId,
                    persistedManifestProvenanceToken = syncException?.persistedManifestProvenanceToken,
                ).snapshot
                failed++
                failureCodes += failureCode
            } finally {
                store.releaseSyncClaim(claim)
            }
            onProgress?.invoke(postMutationSnapshot ?: store.loadItems(cleanScope))
        }

        return OfflineOutboxSyncReport(
            succeededCount = succeeded,
            failedCount = failed,
            skippedCount = skipped,
            failureCodes = failureCodes,
        )
    }

    private fun classifyOutfitFailure(result: OutfitActionResult): OfflineOutboxSyncFailureCode = when (result) {
        OutfitActionResult.NotConnected -> OfflineOutboxSyncFailureCode.NOT_CONNECTED
        is OutfitActionResult.BlockedByRlva -> OfflineOutboxSyncFailureCode.OUTFIT_BLOCKED_BY_RLVA
        is OutfitActionResult.MandatoryBodyPart -> OfflineOutboxSyncFailureCode.OUTFIT_MANDATORY_BODY_PART
        is OutfitActionResult.UnsupportedItem -> OfflineOutboxSyncFailureCode.OUTFIT_UNSUPPORTED_ITEM
        is OutfitActionResult.NotWorn -> OfflineOutboxSyncFailureCode.OUTFIT_NOT_WORN
        is OutfitActionResult.AttachmentLimitReached -> OfflineOutboxSyncFailureCode.OUTFIT_EQUIP_FAILED
        is OutfitActionResult.Failed -> OfflineOutboxSyncFailureCode.OUTFIT_EQUIP_FAILED
        is OutfitActionResult.Success -> OfflineOutboxSyncFailureCode.SYNC_FAILED
    }

    private fun classifyException(
        e: Exception,
        payload: OfflineOutboxPayload,
    ): OfflineOutboxSyncFailureCode = when (e) {
        is OfflineOutboxSyncException -> e.code

        is SocketTimeoutException -> OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT

        is IOException -> OfflineOutboxSyncFailureCode.NETWORK_ERROR

        is IllegalArgumentException -> when (payload) {
            is OfflineOutboxPayload.QueuedImReply -> OfflineOutboxSyncFailureCode.INVALID_RECIPIENT
            is OfflineOutboxPayload.DeferredOutfitEquip -> OfflineOutboxSyncFailureCode.INVALID_OUTFIT_FOLDER
            is OfflineOutboxPayload.OfflineNotecardDraft -> OfflineOutboxSyncFailureCode.SYNC_FAILED
            is OfflineOutboxPayload.DeferredStudioBuildSync -> OfflineOutboxSyncFailureCode.BUILD_FILE_UNAVAILABLE
        }

        else -> OfflineOutboxSyncFailureCode.SYNC_FAILED
    }
}

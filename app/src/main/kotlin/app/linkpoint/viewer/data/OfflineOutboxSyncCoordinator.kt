package app.linkpoint.viewer.data

import app.linkpoint.core.model.OutfitActionResult
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Abstraction over a live connected [app.linkpoint.core.ViewerSession] for executing approved
 * offline outbox actions sequentially.
 */
interface OfflineOutboxSyncGateway {
    fun isConnected(): Boolean
    fun currentAccountScope(): String
    suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String)
    suspend fun createNotecard(title: String, description: String, bodyText: String)
    suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult
}

data class OfflineOutboxSyncReport(
    val succeededCount: Int = 0,
    val failedCount: Int = 0,
    val skippedCount: Int = 0,
    val errors: List<String> = emptyList(),
)

/**
 * Executes user-approved [OfflineOutboxItem] entries sequentially on a connected session.
 *
 * Guarantees:
 * - Never sends across account scopes (verifies [OfflineOutboxSyncGateway.currentAccountScope]
 *   matches [accountScope] before every item).
 * - Persists `PENDING -> SYNCING -> removed` on confirmed success, or `FAILED` with error text on
 *   failure, so retrying failed items never duplicates already-sent items.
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
        val errors = ArrayList<String>()

        for ((index, item) in items.withIndex()) {
            if (!gateway.isConnected() || OfflineOutboxStore.sanitizeScope(gateway.currentAccountScope()) != cleanScope) {
                skipped += items.size - index
                break
            }

            val _ = store.markStatus(
                accountScope = cleanScope,
                itemId = item.id,
                status = OfflineOutboxItemStatus.SYNCING,
                lastError = null,
            )
            onProgress?.invoke(store.loadItems(cleanScope))

            try {
                when (val payload = item.payload) {
                    is OfflineOutboxPayload.QueuedImReply -> {
                        val peerUuid = payload.peerUuidOrNull()
                            ?: throw IllegalArgumentException("Invalid recipient UUID for queued IM.")
                        gateway.sendInstantMessage(
                            peerId = peerUuid,
                            messageBody = payload.messageBody,
                            peerDisplayName = payload.peerDisplayName,
                        )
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
                            ?: throw IllegalArgumentException("Invalid outfit folder UUID.")
                        val result = gateway.wearOutfitFolder(
                            folderId = folderUuid,
                            replace = payload.replace,
                        )
                        if (!result.isSuccess) {
                            throw IllegalStateException(result.toUserMessage())
                        }
                    }
                }
                val _ = store.removeItem(cleanScope, item.id)
                succeeded++
            } catch (e: CancellationException) {
                val _ = store.markStatus(
                    accountScope = cleanScope,
                    itemId = item.id,
                    status = OfflineOutboxItemStatus.PENDING,
                    lastError = null,
                )
                onProgress?.invoke(store.loadItems(cleanScope))
                throw e
            } catch (e: Exception) {
                val errorMessage = e.message?.takeIf { it.isNotBlank() } ?: "Sync failed."
                val _ = store.markStatus(
                    accountScope = cleanScope,
                    itemId = item.id,
                    status = OfflineOutboxItemStatus.FAILED,
                    lastError = errorMessage,
                )
                failed++
                errors += errorMessage
            }
            onProgress?.invoke(store.loadItems(cleanScope))
        }

        return OfflineOutboxSyncReport(
            succeededCount = succeeded,
            failedCount = failed,
            skippedCount = skipped,
            errors = errors,
        )
    }
}

package app.linkpoint.core

import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import java.lang.ref.WeakReference
import java.util.UUID

internal data class ActiveUploadScope(
    val id: UUID,
    val identity: SessionIdentity,
    val circuit: WeakReference<Circuit>,
)

/**
 * Tracks the active connected session/circuit scope for paid asset uploads and publishes
 * post-commit inventory/balance updates only while that scope remains current.
 */
internal class ViewerSessionAssetUploadScope(
    private val session: ViewerSession,
) {
    private val lock = Any()
    private var activeScope: ActiveUploadScope? = null

    fun currentUploadScope(): ActiveUploadScope? = synchronized(lock) {
        with(session) {
            val identity = snapshotSessionIdentity()
            val activeCircuit = circuit
            if (_state.value != ConnectionState.CONNECTED || tearingDown || identity == null || activeCircuit == null) {
                activeScope = null
                return@synchronized null
            }
            activeScope?.takeIf { it.identity == identity && it.circuit.get() === activeCircuit }
                ?: ActiveUploadScope(UUID.randomUUID(), identity, WeakReference(activeCircuit)).also { activeScope = it }
        }
    }

    fun isQuoteCurrent(quote: AssetUploadQuote): Boolean = quote.uploadScopeId != null && quote.uploadScopeId == currentUploadScope()?.id

    fun requireScopeUnchanged(scopeId: UUID) {
        if (currentUploadScope()?.id != scopeId) {
            throw IllegalStateException("Upload session changed. Request a new quote.")
        }
    }

    suspend fun publishCommittedUploadReceipt(
        quote: AssetUploadQuote,
        uploadScope: ActiveUploadScope,
        resolvedAssetId: UUID,
        resolvedItemId: UUID,
        syncFolder: Boolean,
        refreshBalanceAfter: Boolean,
    ): AssetUploadResult {
        with(session) {
            // The server has committed the upload. Return its receipt even if the resident
            // switched sessions while awaiting HTTP; never publish it into a newer inventory.
            val result = AssetUploadResult(
                assetId = resolvedAssetId,
                inventoryItemId = resolvedItemId,
                folderId = quote.folderId,
                uploadPrice = quote.uploadPrice,
            )
            if (!isQuoteCurrent(quote)) return result

            if (quote.folderId != Messages.NULL_UUID) {
                val createdItem = InventoryItem(
                    id = resolvedItemId,
                    parentId = quote.folderId,
                    name = quote.name,
                    assetType = quote.assetTypeCode,
                    invType = quote.invTypeCode,
                    description = quote.description,
                    assetId = resolvedAssetId,
                    creatorId = uploadScope.identity.agentId,
                    ownerId = uploadScope.identity.agentId,
                    nextOwnerMask = quote.nextOwnerMask.toLong() and 0xFFFFFFFFL,
                    creationDate = (System.currentTimeMillis() / 1000L).toInt(),
                )
                updateInventoryState { st, index ->
                    if (!isQuoteCurrent(quote)) return@updateInventoryState st
                    val existing = st.items[quote.folderId].orEmpty().filterNot { it.id == resolvedItemId }
                    index[resolvedItemId] = quote.folderId
                    st.copy(items = st.items + (quote.folderId to (existing + createdItem)))
                }
                if (syncFolder && isQuoteCurrent(quote)) {
                    try {
                        fetchInventoryFolder(quote.folderId)
                    } catch (_: CancellationException) {
                        return result
                    } catch (_: Exception) {
                        // Keep the optimistic inventory entry if the follow-up folder sync transiently fails.
                    }
                }
            }
            if (refreshBalanceAfter && isQuoteCurrent(quote)) {
                try {
                    refreshBalance()
                } catch (_: CancellationException) {
                    return result
                } catch (_: Exception) {
                    // Do not fail a completed upload if the follow-up balance refresh fails.
                }
            }
            if (isQuoteCurrent(quote)) {
                system(SystemChatReason.UploadedAsset(quote.assetType, quote.name))
            }
            return result
        }
    }
}

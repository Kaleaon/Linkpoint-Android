package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.METHOD_GLTF_MATERIAL_OVERRIDE
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.parseOverridePayload
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.onGenericStreaming(
    m: Incoming.GenericStreaming,
    targetScene: SceneStore = scene,
): Boolean {
    if (m.method != METHOD_GLTF_MATERIAL_OVERRIDE) {
        unknownStreamingMethods += m.method
        return false
    }
    return try {
        targetScene.applyOverride(parseOverridePayload(m.data))
        true
    } catch (_: IllegalArgumentException) {
        // Malformed override payload: drop it, apply nothing.
        false
    }
}

internal fun ViewerSession.rejectLiveInventoryDelivery(
    items: List<InventoryItem>,
    callbackIds: List<Long>,
    transactionId: UUID,
) {
    val syntheticIdsToRemove = LinkedHashSet<UUID>()
    val failedDeferreds = ArrayList<CompletableDeferred<InventoryItem>>()
    val hasTxId = transactionId != Messages.NULL_UUID
    if (items.isEmpty()) {
        if (hasTxId) {
            for (pending in pendingCreations.toList()) {
                if (pending.transactionId == transactionId && pendingCreations.remove(pending)) {
                    if (pending.syntheticItemId != Messages.NULL_UUID) {
                        syntheticIdsToRemove += pending.syntheticItemId
                    }
                    pending.deferred?.let { failedDeferreds += it }
                }
            }
            for (pending in pendingInventoryUpdates.toList()) {
                if (pending.transactionId == transactionId && pendingInventoryUpdates.remove(pending)) {
                    failedDeferreds += pending.deferred
                }
            }
        }
    } else {
        for ((index, item) in items.withIndex()) {
            val cbId = callbackIds.getOrNull(index) ?: 0L
            val matchedCreation = pendingCreations.firstOrNull { pending ->
                (cbId != 0L && pending.callbackId == cbId) ||
                    (hasTxId && pending.transactionId == transactionId)
            }
            if (matchedCreation != null && pendingCreations.remove(matchedCreation)) {
                if (matchedCreation.syntheticItemId != Messages.NULL_UUID) {
                    syntheticIdsToRemove += matchedCreation.syntheticItemId
                }
                matchedCreation.deferred?.let { failedDeferreds += it }
            }
            val matchedUpdate = pendingInventoryUpdates.firstOrNull { pending ->
                (cbId != 0L && pending.callbackId == cbId) ||
                    (hasTxId && pending.transactionId == transactionId) ||
                    (item.id == pending.itemId && item.assetId == pending.expectedAssetId)
            }
            if (matchedUpdate != null && pendingInventoryUpdates.remove(matchedUpdate)) {
                failedDeferreds += matchedUpdate.deferred
            }
        }
    }
    if (syntheticIdsToRemove.isNotEmpty()) {
        updateInventoryState { st, index ->
            var changed = false
            for (itemId in syntheticIdsToRemove) {
                if (index.remove(itemId) != null) changed = true
            }
            val updatedItems = st.items.mapValues { (_, list) ->
                if (list.any { it.id in syntheticIdsToRemove }) {
                    changed = true
                    list.filterNot { it.id in syntheticIdsToRemove }
                } else {
                    list
                }
            }
            if (changed) st.copy(items = updatedItems) else st
        }
    }
    if (failedDeferreds.isNotEmpty()) {
        val error = java.io.IOException("Simulator rejected inventory update")
        for (deferred in failedDeferreds) {
            val _ = deferred.completeExceptionally(error)
        }
    }
}

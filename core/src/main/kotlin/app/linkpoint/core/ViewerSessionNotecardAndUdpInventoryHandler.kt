package app.linkpoint.core

import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import java.util.UUID

internal suspend fun ViewerSession.fetchNotecardBytesByAssetId(
    assetId: UUID,
    bypassRlvaViewNote: Boolean = false,
): ByteArray {
    if (!bypassRlvaViewNote) {
        requireRlvaCanViewNote()
    }
    if (isSentinelTextAssetId(assetId)) {
        throw java.io.IOException("This notecard has no readable asset ID.")
    }
    val cacheKey = "notecard_$assetId"
    val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
    if (cached != null) {
        onNotecardCached?.invoke(
            NotecardCachedEvent(
                assetId = assetId,
                originScope = activeConnectedOriginScopeOrNull(),
                fromLocalCache = true,
            ),
        )
        return cached
    }
    requireConnected()
    val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
        ?: throw java.io.IOException("This region does not offer the ViewerAsset capability.")
    val expectedIdentity = snapshotSessionIdentity()
    val expectedGeneration = groupNoticeDigestConnectionGeneration.get()
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val expectedOrigin = snapshotCurrentOriginScope()
    val url = viewerAssetUrl(cap, "notecard_id", assetId)
    val r = http.get(url, mapOf("Accept" to "application/octet-stream"), 25_000)
    if (!r.ok) {
        throw java.io.IOException("Could not download notecard (HTTP ${r.status}).")
    }
    if (isSameNotecardSession(expectedIdentity, expectedGeneration, expectedDirGen)) {
        withContext(Dispatchers.IO) {
            assetDiskCache?.put(cacheKey, r.body, expectedDirGeneration = expectedDirGen)
        }
        onNotecardCached?.invoke(
            NotecardCachedEvent(
                assetId = assetId,
                originScope = expectedOrigin,
                fromLocalCache = false,
            ),
        )
    }
    return r.body
}

/**
 * Fetches and parses a notecard asset (`AT_NOTECARD = 7`) through the region's `ViewerAsset`
 * capability (`?notecard_id=<assetId>`), preserving any `LLEmbeddedItems` block.
 */
internal suspend fun ViewerSession.fetchNotecardImpl(item: InventoryItem): ParsedNotecard {
    requireRlvaCanViewNote()
    requireConnected()
    val resolved = _inventory.value.resolveItem(item)
    if (resolved.isLink) {
        throw java.io.IOException("This linked notecard's original item is not loaded yet.")
    }
    val assetId = resolved.assetId
        ?: throw java.io.IOException("This notecard has no readable asset ID.")
    return fetchNotecardByAssetId(assetId)
}

internal fun ViewerSession.createUdpInventoryPacketSender(): UdpInventoryPacketSender = object : UdpInventoryPacketSender {
    private fun requireActiveCircuit(): Circuit = circuit ?: throw IllegalStateException("Not connected to simulator circuit")

    override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
        requireActiveCircuit().send(Messages.createInventoryFolder(agentId, sessionId, folderId, parentId, name, folderType))
    }

    override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
        requireActiveCircuit().send(Messages.updateInventoryFolder(agentId, sessionId, folderId, parentId, name, folderType))
    }

    override fun moveFolder(folderId: UUID, targetFolderId: UUID) {
        requireActiveCircuit().send(Messages.moveInventoryFolder(agentId, sessionId, folderId, targetFolderId))
    }

    override fun removeFolder(folderId: UUID) {
        requireActiveCircuit().send(Messages.removeInventoryFolder(agentId, sessionId, folderId))
    }

    override fun purgeFolder(folderId: UUID) {
        requireActiveCircuit().send(Messages.purgeInventoryDescendents(agentId, sessionId, folderId))
    }

    override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) {
        requireActiveCircuit().send(Messages.moveInventoryItem(agentId, sessionId, itemId, targetFolderId, newName))
    }

    override suspend fun copyItem(
        itemId: UUID,
        targetFolderId: UUID,
        newName: String,
        oldAgentId: UUID?,
    ): String? = run {
        val activeCircuit = circuit ?: return null
        val callbackId = nextInventoryCallbackId()
        val replyDeferred = CompletableDeferred<InventoryItem>()
        val pending = PendingInventoryCreation(
            callbackId = callbackId,
            transactionId = Messages.NULL_UUID,
            syntheticItemId = Messages.NULL_UUID,
            folderId = targetFolderId,
            deferred = replyDeferred,
        )
        registerPendingCreation(pending)
        try {
            activeCircuit.send(
                Messages.copyInventoryItem(
                    agentId = agentId,
                    sessionId = sessionId,
                    oldItemId = itemId,
                    newFolderId = targetFolderId,
                    newName = newName,
                    oldAgentId = oldAgentId ?: agentId,
                    callbackId = callbackId,
                ),
            )
            withTimeoutOrNull(udpLinkReplyTimeoutMs) { replyDeferred.await() }
                ?.id
                ?.takeIf { it != Messages.NULL_UUID && it != itemId && it != targetFolderId }
                ?.toString()
        } finally {
            pendingCreations.remove(pending)
        }
    }

    override fun updateItem(item: InventoryItem) {
        requireActiveCircuit().send(Messages.updateInventoryItem(agentId, sessionId, item))
    }

    override fun removeItem(itemId: UUID) {
        requireActiveCircuit().send(Messages.removeInventoryItem(agentId, sessionId, itemId))
    }

    override suspend fun linkItem(
        folderId: UUID,
        targetId: UUID,
        assetType: Int,
        invType: Int,
        name: String,
        description: String,
    ): String? = run {
        val activeCircuit = requireActiveCircuit()
        val callbackId = nextInventoryCallbackId()
        val transactionId = UUID.randomUUID()
        val deferred = CompletableDeferred<UdpLinkReply>()
        val request = PendingLinkRequest(
            callbackId = callbackId,
            transactionId = transactionId,
            folderId = folderId,
            targetId = targetId,
            deferred = deferred,
        )
        pendingLinkRequests[callbackId] = request
        recordLocalInventoryTransaction(transactionId)
        try {
            activeCircuit.send(
                Messages.linkInventoryItem(
                    agentId = agentId,
                    sessionId = sessionId,
                    folderId = folderId,
                    oldItemId = targetId,
                    assetType = assetType,
                    invType = invType,
                    name = name,
                    description = description,
                    callbackId = callbackId,
                    transactionId = transactionId,
                ),
            )
            when (val reply = withTimeoutOrNull(udpLinkReplyTimeoutMs) { deferred.await() }) {
                is UdpLinkReply.Approved ->
                    reply.itemId
                        ?.takeIf { it != Messages.NULL_UUID && it != targetId }
                        ?.toString()

                UdpLinkReply.Rejected -> throw java.io.IOException(
                    "Simulator rejected inventory link for $targetId",
                )

                null -> null
            }
        } finally {
            pendingLinkRequests.remove(callbackId, request)
        }
    }
}

package app.linkpoint.core

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryMutationOp
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

private const val INV_TYPE_WEARABLE = 18

/**
 * Resolves the `TransactionID` sent in UDP `CreateInventoryItem`.
 *
 * When creating a new default wearable (`invType == 18`) with no pre-uploaded asset transaction
 * (`!recordSyntheticItemId`), Second Life and OpenSim expect [Messages.NULL_UUID] so the simulator
 * creates a default wearable item immediately instead of waiting on or misinterpreting an asset
 * upload transaction.
 */
internal fun resolveUdpInventoryCreationTransactionId(
    invType: Int,
    recordSyntheticItemId: Boolean,
): UUID = if (invType == INV_TYPE_WEARABLE && !recordSyntheticItemId) {
    Messages.NULL_UUID
} else {
    UUID.randomUUID()
}

/**
 * Matches a delivered `UpdateCreateInventoryItem` / `BulkUpdateInventory` item against
 * [pendingCreations].
 *
 * Prefers exact correlation by non-zero [callbackId] or non-null [transactionId]. When a simulator
 * omits [callbackId] (`callbackId == 0L`) and either omits [transactionId] or replies with a
 * server-generated [transactionId] for a `NULL_UUID` creation request (such as default wearables),
 * falls back to matching by `(folderId, assetType, name)` (preferring a matching wearable flag when
 * multiple candidates share the same tuple), while rejecting null item IDs.
 */
internal fun matchPendingInventoryCreation(
    pendingCreations: List<PendingInventoryCreation>,
    item: InventoryItem,
    callbackId: Long,
    transactionId: UUID,
): PendingInventoryCreation? {
    val exact = pendingCreations.firstOrNull { pending ->
        (callbackId != 0L && pending.callbackId == callbackId) ||
            (transactionId != Messages.NULL_UUID && pending.transactionId == transactionId)
    }
    if (exact != null) return exact
    if (callbackId != 0L) return null
    if (item.id == Messages.NULL_UUID) return null
    val incomingName = item.name.trim()
    val hasIncomingTxId = transactionId != Messages.NULL_UUID
    val tupleMatches = pendingCreations.filter { pending ->
        if (hasIncomingTxId && pending.transactionId != Messages.NULL_UUID) return@filter false
        val folderMatches = item.parentId == pending.folderId ||
            (item.parentId == Messages.NULL_UUID && pending.folderId != Messages.NULL_UUID)
        folderMatches &&
            pending.assetType >= 0 &&
            item.assetType == pending.assetType &&
            pending.name.isNotBlank() &&
            incomingName.equals(pending.name.trim(), ignoreCase = true)
    }
    if (tupleMatches.isEmpty()) return null
    val itemWearableFlag = item.flags and 0xFF
    return tupleMatches.firstOrNull { pending ->
        pending.folderId == item.parentId &&
            pending.wearableType != 0 &&
            (pending.wearableType and 0xFF) == itemWearableFlag
    } ?: tupleMatches.firstOrNull { pending ->
        pending.folderId == item.parentId
    } ?: tupleMatches.firstOrNull { pending ->
        pending.wearableType != 0 && (pending.wearableType and 0xFF) == itemWearableFlag
    } ?: tupleMatches.first()
}

/**
 * Counts items in [items] that pass the hard creation-candidate filters (`!in beforeIds`,
 * non-null item ID when [rejectNullItemId] is true, and matching [assetType]).
 */
internal fun countFilteredInventoryCandidates(
    items: List<InventoryItem>,
    beforeIds: Set<UUID>,
    assetType: Int,
    rejectNullItemId: Boolean,
): Int = items.count { candidate ->
    candidate.id !in beforeIds &&
        (!rejectNullItemId || candidate.id != Messages.NULL_UUID) &&
        candidate.assetType == assetType
}

/**
 * Tiered candidate matcher for reconciling a newly created inventory item from folder contents
 * or live inventory delivery events.
 *
 * Hard invariants that are never relaxed:
 * - rejects any item present in [beforeIds]
 * - rejects [Messages.NULL_UUID] item IDs when [rejectNullItemId] is true
 * - requires exact [assetType]
 *
 * Matching tiers:
 * 1. Exact `assetType`, `invType`, wearable `flags`, and `name`.
 * 2. Exact `assetType`, `invType`, and `name` when the simulator omits wearable `flags` (`0`).
 * 3. Exact `assetType` and `name` when the simulator omits `inv_type` (`<= 0`), preferring exact
 *    wearable `flags` then omitted `flags` (`0`), while still rejecting explicit conflicting
 *    `invType` values or conflicting non-zero wearable slot flags.
 */
internal fun matchCreatedInventoryCandidateInternal(
    items: List<InventoryItem>,
    beforeIds: Set<UUID>,
    assetType: Int,
    invType: Int,
    wearableType: Int,
    name: String,
    rejectNullItemId: Boolean,
): InventoryItem? {
    val eligible = items.filter { candidate ->
        candidate.id !in beforeIds &&
            (!rejectNullItemId || candidate.id != Messages.NULL_UUID) &&
            candidate.assetType == assetType
    }
    if (eligible.isEmpty()) return null

    fun List<InventoryItem>.pickByName(): InventoryItem? = if (name.isNotBlank()) {
        firstOrNull { it.name.equals(name, ignoreCase = true) }
    } else {
        firstOrNull()
    }

    val expectedWearableFlag = wearableType and 0xFF
    val exactInvType = eligible.filter { it.invType == invType }

    // Tier 1: exact assetType + invType + wearable flags + name.
    val tier1 = when {
        expectedWearableFlag != 0 -> exactInvType.filter { (it.flags and 0xFF) == expectedWearableFlag }

        invType == INV_TYPE_WEARABLE -> {
            // WearableType.SHAPE uses code 0; reject non-zero body-part/clothing slots (e.g. SKIN=1, HAIR=2).
            exactInvType.filter { (it.flags and 0xFF) == 0 }
        }

        else -> exactInvType
    }
    tier1.pickByName()?.let { return it }

    // Tier 2: exact assetType + invType + name with omitted wearable flags (0).
    if (expectedWearableFlag != 0) {
        exactInvType.filter { (it.flags and 0xFF) == 0 }.pickByName()?.let { return it }
    }

    // Tier 3: simulator omitted inv_type (<= 0) and/or wearable flags (0) in FetchInventoryDescendents2.
    // Requires a non-blank name and still rejects explicit conflicting invType values or conflicting
    // non-zero wearable flags.
    if (name.isNotBlank()) {
        val omittedInvType = eligible.filter { it.invType <= 0 }
        if (omittedInvType.isNotEmpty()) {
            if (expectedWearableFlag != 0) {
                omittedInvType.filter { (it.flags and 0xFF) == expectedWearableFlag }.pickByName()?.let { return it }
                omittedInvType.filter { (it.flags and 0xFF) == 0 }.pickByName()?.let { return it }
            } else if (invType == INV_TYPE_WEARABLE) {
                omittedInvType.filter { (it.flags and 0xFF) == 0 }.pickByName()?.let { return it }
            } else {
                omittedInvType.pickByName()?.let { return it }
            }
        }
    }

    return null
}

internal fun resolveFolderFetchTransport(
    session: ViewerSession,
    folderId: UUID,
    pollAttemptsExecuted: Int,
): String = with(session) {
    if (pollAttemptsExecuted <= 0) return "none"
    val isLibrary = _inventory.value.isLibraryFolder(folderId)
    val caps = _capabilities.value
    if (isLibrary && !caps["FetchLibDescendents2"].isNullOrBlank()) {
        return "FetchLibDescendents2"
    }
    if (!caps["FetchInventoryDescendents2"].isNullOrBlank()) {
        return "FetchInventoryDescendents2"
    }
    if (_gridCapabilityProfile.value.supportsUdpInventoryFolderFetch) {
        return "udp"
    }
    return "unavailable"
}

internal suspend fun executeCreateInventoryItemViaUdpWithDiagnostics(
    session: ViewerSession,
    circuit: Circuit,
    folderId: UUID,
    assetType: Int,
    invType: Int,
    wearableType: Int = 0,
    name: String,
    description: String,
    nextOwnerMask: Long? = null,
    groupMask: Long? = null,
    everyoneMask: Long? = null,
    recordSyntheticItemId: Boolean,
    rejectNullItemId: Boolean,
): UdpInventoryCreationOutcome = with(session) {
    val startNanos = System.nanoTime()
    val categoryDefaults = defaultCreationPermissions().forAssetTypeCode(assetType)
    val resolvedNextOwnerMask = nextOwnerMask ?: categoryDefaults.nextOwnerMask
    val resolvedGroupMask = (groupMask ?: categoryDefaults.groupMask) and 0xFFFFFFFFL
    val resolvedEveryoneMask = (everyoneMask ?: categoryDefaults.everyoneMask) and 0xFFFFFFFFL
    val beforeIds = _inventory.value.items[folderId]
        .orEmpty()
        .mapNotNullTo(HashSet()) { item -> item.id.takeUnless { it == Messages.NULL_UUID } }
    val replyDeferred = CompletableDeferred<InventoryItem>()
    val registeredPending = ArrayList<PendingInventoryCreation>(2)
    val observedDeliveryEvents = AtomicInteger(0)
    var pollAttemptsExecuted = 0
    var retriesSent = 0
    var lastFolderFetchError: Throwable? = null

    fun resolveSecondarySystemFolderId(): UUID? {
        val inv = _inventory.value
        if (folderId != inv.rootId) return null
        return inv.personalSystemFolderId(assetType)?.takeIf { it != folderId && it != Messages.NULL_UUID }
    }

    fun sendCreateRequest() {
        val callbackId = nextInventoryCallbackId()
        val txId = resolveUdpInventoryCreationTransactionId(
            invType = invType,
            recordSyntheticItemId = recordSyntheticItemId,
        )
        val pending = PendingInventoryCreation(
            callbackId = callbackId,
            transactionId = txId,
            syntheticItemId = if (recordSyntheticItemId) txId else Messages.NULL_UUID,
            folderId = folderId,
            deferred = replyDeferred,
            assetType = assetType,
            wearableType = wearableType,
            name = name,
        )
        registeredPending += pending
        registerPendingCreation(pending)
        if (txId != Messages.NULL_UUID) {
            recordLocalInventoryTransaction(txId)
        }
        if (recordSyntheticItemId && txId != Messages.NULL_UUID) {
            recordLocalInventoryIds(txId)
        }
        circuit.send(
            Messages.createInventoryItem(
                agentId = agentId,
                sessionId = sessionId,
                folderId = folderId,
                transactionId = txId,
                callbackId = callbackId,
                nextOwnerMask = resolvedNextOwnerMask,
                assetType = assetType,
                invType = invType,
                wearableType = wearableType,
                name = name,
                description = description,
            ),
        )
    }

    suspend fun awaitCompletedReplyOrNull(): InventoryItem? {
        if (!replyDeferred.isCompleted) return null
        return try {
            replyDeferred.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun raceReplyAgainstDelay(delayMs: Long): InventoryItem? {
        val boundedDelay = delayMs.coerceAtLeast(1L)
        if (replyDeferred.isCompleted) {
            val resolved = awaitCompletedReplyOrNull()
            if (resolved != null) return resolved
            delay(boundedDelay)
            return null
        }
        return try {
            withTimeoutOrNull(boundedDelay) { replyDeferred.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    fun findInFolder(): InventoryItem? {
        val inv = _inventory.value
        matchCreatedInventoryCandidateInternal(
            items = inv.items[folderId].orEmpty(),
            beforeIds = beforeIds,
            assetType = assetType,
            invType = invType,
            wearableType = wearableType,
            name = name,
            rejectNullItemId = rejectNullItemId,
        )?.let { return it }
        val secondaryFolder = resolveSecondarySystemFolderId() ?: return null
        return matchCreatedInventoryCandidateInternal(
            items = inv.items[secondaryFolder].orEmpty(),
            beforeIds = beforeIds,
            assetType = assetType,
            invType = invType,
            wearableType = wearableType,
            name = name,
            rejectNullItemId = rejectNullItemId,
        )
    }

    val deliveryListenerJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        inventoryDeliveries.collect { event ->
            val _ = observedDeliveryEvents.incrementAndGet()
            if (replyDeferred.isCompleted) return@collect
            val secondaryFolder = resolveSecondarySystemFolderId()
            val deliveredInFolder = event.items.filter { candidate ->
                candidate.parentId == folderId ||
                    candidate.parentId == Messages.NULL_UUID ||
                    (secondaryFolder != null && candidate.parentId == secondaryFolder)
            }
            if (deliveredInFolder.isEmpty()) return@collect
            val matched = matchCreatedInventoryCandidateInternal(
                items = deliveredInFolder,
                beforeIds = beforeIds,
                assetType = assetType,
                invType = invType,
                wearableType = wearableType,
                name = name,
                rejectNullItemId = rejectNullItemId,
            )
            if (matched != null) {
                val _ = replyDeferred.complete(matched)
            }
        }
    }

    val inventoryStateListenerJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        _inventory.collect {
            if (replyDeferred.isCompleted) return@collect
            val matched = findInFolder()
            if (matched != null) {
                val _ = replyDeferred.complete(matched)
            }
        }
    }

    // Prefer the direct UpdateCreateInventoryItem / BulkUpdateInventory server push.
    var created: InventoryItem? = null
    try {
        sendCreateRequest()
        created = withTimeoutOrNull(udpInventoryCreateTimeoutMs) { replyDeferred.await() }
            ?: awaitCompletedReplyOrNull()
            ?: findInFolder()
        // Fallback for simulators that do not push UpdateCreateInventoryItem promptly: refresh the folder.
        if (created == null) {
            if (_capabilities.value["FetchInventoryDescendents2"].isNullOrBlank()) {
                awaitCapabilitiesIfPending()
            }
            val totalPolls = udpInventoryFallbackPollAttempts.coerceAtLeast(0)
            val maxRetries = udpInventoryCreateMaxRetries.coerceAtLeast(0).coerceAtMost(1)
            val retryTriggerPolls = if (totalPolls >= 2) {
                (totalPolls - 1).coerceAtMost(((totalPolls * 2) / 3).coerceAtLeast(1))
            } else {
                Int.MAX_VALUE
            }
            val baseDelayMs = udpInventoryFallbackPollDelayMs.coerceAtLeast(1L)
            val maxDelayMs = udpInventoryFallbackPollMaxDelayMs.coerceAtLeast(baseDelayMs)
            var lastFolderFetchSucceeded = false
            var passAttemptIndex = 0
            for (attempt in 0 until totalPolls) {
                val backoffDelayMs = (baseDelayMs * (1L shl passAttemptIndex.coerceAtMost(10)))
                    .coerceIn(1L, maxDelayMs)
                passAttemptIndex++
                created = raceReplyAgainstDelay(backoffDelayMs)
                if (created != null) break
                pollAttemptsExecuted++
                try {
                    markInventoryFolderStale(folderId)
                    fetchInventoryFolder(folderId, force = true)
                    lastFolderFetchSucceeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastFolderFetchSucceeded = false
                    lastFolderFetchError = e
                }
                created = awaitCompletedReplyOrNull() ?: findInFolder()
                if (created != null) break

                // Allow at most one idempotent retry only after folder reconciliation confirms absence
                // and only when at least one poll remains to observe the retried creation.
                val canRetry = retriesSent < maxRetries &&
                    attempt + 1 >= retryTriggerPolls &&
                    attempt < totalPolls - 1 &&
                    lastFolderFetchSucceeded &&
                    !replyDeferred.isCompleted
                if (canRetry) {
                    // Double-check local folder state right before resending to avoid duplicates.
                    created = awaitCompletedReplyOrNull() ?: findInFolder()
                    if (created != null) break
                    retriesSent++
                    passAttemptIndex = 0
                    sendCreateRequest()
                    created = try {
                        withTimeoutOrNull(udpInventoryCreateTimeoutMs) { replyDeferred.await() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    } ?: awaitCompletedReplyOrNull() ?: findInFolder()
                    if (created != null) break
                }
            }
        }
    } finally {
        deliveryListenerJob.cancel()
        inventoryStateListenerJob.cancel()
        for (pending in registeredPending) {
            val _ = pendingCreations.remove(pending)
        }
    }
    val finalItem = if (rejectNullItemId) created?.takeUnless { it.id == Messages.NULL_UUID } else created
    var resultItem = finalItem
    if (finalItem != null) {
        recordLocalInventoryIds(finalItem.id)
        // Zero is a real privacy preference, not "leave the simulator defaults unchanged".
        val needsSharingUpdate = finalItem.groupMask != resolvedGroupMask ||
            finalItem.everyoneMask != resolvedEveryoneMask
        if (needsSharingUpdate) {
            val updatedItem = finalItem.copy(
                groupMask = resolvedGroupMask,
                everyoneMask = resolvedEveryoneMask,
            ).withRecomputedCrc32()
            try {
                if (circuit.isClosed) {
                    throw java.io.IOException("circuit closed")
                }
                circuit.send(
                    Messages.updateInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        item = updatedItem,
                    ),
                )
                updateInventoryState { st, index ->
                    val parentId = updatedItem.parentId.takeUnless { it == Messages.NULL_UUID } ?: folderId
                    val existing = st.items[parentId].orEmpty()
                    val nextList = if (existing.any { it.id == updatedItem.id }) {
                        existing.map { if (it.id == updatedItem.id) updatedItem else it }
                    } else {
                        existing + updatedItem
                    }
                    index[updatedItem.id] = parentId
                    st.copy(items = st.items + (parentId to nextList))
                }
                resultItem = updatedItem
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "update failed"
                val warning = "Created \"${finalItem.name}\" but could not apply default sharing permissions ($detail)."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = warning,
                        typedReason = SessionNoticeReason.InventoryMutationFailed(
                            operation = InventoryMutationOp.UPDATE_ITEM_PERMISSIONS,
                            detail = detail,
                        ),
                    ),
                )
            }
        }
    }
    val finalFolderItems = _inventory.value.items[folderId].orEmpty()
    val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
    UdpInventoryCreationOutcome(
        item = resultItem,
        elapsedMs = elapsedMs,
        pollAttempts = pollAttemptsExecuted,
        retriesSent = retriesSent,
        lastFolderFetchError = lastFolderFetchError,
        targetFolderItemCount = finalFolderItems.size,
        filteredCandidateCount = countFilteredInventoryCandidates(
            items = finalFolderItems,
            beforeIds = beforeIds,
            assetType = assetType,
            rejectNullItemId = rejectNullItemId,
        ),
        observedDeliveryEvents = observedDeliveryEvents.get(),
        fetchTransport = resolveFolderFetchTransport(session, folderId, pollAttemptsExecuted),
    )
}

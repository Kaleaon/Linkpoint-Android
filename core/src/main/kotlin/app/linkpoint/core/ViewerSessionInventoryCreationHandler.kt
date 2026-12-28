package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_WEARABLES_SYNC_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Copies an embedded item from a notecard into the resident's inventory via
 * `CopyInventoryFromNotecard` (Low 265), resolving the default system folder via
 * [defaultFolderForAssetType] when [targetFolderId] is null, and reconciling the new item
 * from `BulkUpdateInventory` or a fallback folder refresh.
 */
internal suspend fun ViewerSession.copyInventoryFromNotecardAsyncImpl(
    notecardItemId: UUID,
    embeddedItem: NotecardEmbeddedItem,
    targetFolderId: UUID? = null,
    objectId: UUID = Messages.NULL_UUID,
    deliveryTimeoutMs: Long = 3_500L,
): UUID {
    requireConnected()
    require(notecardItemId != Messages.NULL_UUID) { "Notecard item ID is unavailable." }
    require(embeddedItem.itemId != Messages.NULL_UUID) { "Embedded item ID is unavailable." }
    val inv = _inventory.value
    val resolvedFolderId = targetFolderId?.takeIf { it != Messages.NULL_UUID }
        ?: defaultFolderForAssetType(embeddedItem.assetType).takeIf { it != Messages.NULL_UUID }
        ?: inv.rootId
        ?: throw IllegalStateException("Inventory root is unavailable.")
    requireValidInventoryDestination(destinationFolderId = resolvedFolderId, allowTrash = false)
    val beforeIds = _inventory.value.items[resolvedFolderId].orEmpty().mapTo(HashSet()) { it.id }

    val deliveredDeferred = CompletableDeferred<InventoryItem>()
    val listenerJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        inventoryDeliveries.collect { event ->
            val matching = event.items.filter { candidate ->
                candidate.parentId == resolvedFolderId &&
                    candidate.id != Messages.NULL_UUID &&
                    candidate.id != resolvedFolderId &&
                    candidate.id !in beforeIds
            }
            val best = matching.firstOrNull {
                it.name.equals(embeddedItem.name, ignoreCase = true) &&
                    (embeddedItem.assetType < 0 || it.assetType == embeddedItem.assetType)
            }
                ?: matching.firstOrNull { embeddedItem.assetType >= 0 && it.assetType == embeddedItem.assetType }
                ?: matching.firstOrNull { it.name.equals(embeddedItem.name, ignoreCase = true) }
                ?: matching.firstOrNull()
            if (best != null) {
                val _ = deliveredDeferred.complete(best)
            }
        }
    }
    val delivered = try {
        circuit!!.send(
            Messages.copyInventoryFromNotecard(
                agentId = agentId,
                sessionId = sessionId,
                notecardItemId = notecardItemId,
                itemId = embeddedItem.itemId,
                folderId = resolvedFolderId,
                objectId = objectId,
            ),
        )
        withTimeoutOrNull(deliveryTimeoutMs) { deliveredDeferred.await() }
    } finally {
        listenerJob.cancel()
    }
    if (delivered != null) {
        recordLocalInventoryIds(delivered.id)
        return delivered.id
    }

    var refreshError: Throwable? = null
    try {
        fetchInventoryFolder(resolvedFolderId, force = true)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        refreshError = t
    }
    val candidates = _inventory.value.items[resolvedFolderId].orEmpty().filter { candidate ->
        candidate.id != Messages.NULL_UUID &&
            candidate.id != resolvedFolderId &&
            candidate.id !in beforeIds
    }
    val matched = candidates.firstOrNull {
        it.name.equals(embeddedItem.name, ignoreCase = true) &&
            (embeddedItem.assetType < 0 || it.assetType == embeddedItem.assetType)
    }
        ?: candidates.firstOrNull { embeddedItem.assetType >= 0 && it.assetType == embeddedItem.assetType }
        ?: candidates.firstOrNull { it.name.equals(embeddedItem.name, ignoreCase = true) }
        ?: candidates.firstOrNull()
        ?: throw java.io.IOException(
            "Server did not confirm inventory copy of \"${embeddedItem.name}\".",
            refreshError,
        )
    recordLocalInventoryIds(matched.id)
    return matched.id
}

/**
 * Save plain UTF-8 text into an agent inventory notecard (`AT_NOTECARD = 7`) via Second Life's
 * standard two-step `UpdateNotecardAgentInventory` capability. Returns the newly minted asset ID.
 *
 * Preserves any existing `LLEmbeddedItems` block by reusing [embeddedItemsBlock] when supplied,
 * serializing [embeddedItems] after enforcing Second Life copy-and-transfer eligibility, or
 * loading the existing raw asset from [assetDiskCache] / `ViewerAsset` when
 * [preserveExistingEmbeddedItems] is true. Fails closed with [java.io.IOException] if an
 * existing asset cannot be loaded so embedded inventory items are never silently stripped.
 */
internal suspend fun ViewerSession.saveNotecardTextImpl(
    item: InventoryItem,
    plainText: String,
    embeddedItemsBlock: ByteArray? = null,
    preserveExistingEmbeddedItems: Boolean = true,
    embeddedItems: List<InventoryItem>? = null,
): UUID? {
    requireRlvaCanViewNote()
    requireConnected()
    NotecardParser.requireValidBodyByteLength(plainText)
    val resolved = requireEditableInventoryItem(item, "notecard")
    val serializedAttachments = embeddedItems?.let { serializeValidatedNotecardAttachments(it) }
    val cap = _capabilities.value["UpdateNotecardAgentInventory"]?.takeIf { it.isNotBlank() }
        ?: throw java.io.IOException("This region does not advertise UpdateNotecardAgentInventory.")
    val resolvedEmbeddedItemsBlock = when {
        serializedAttachments != null -> serializedAttachments

        embeddedItemsBlock != null -> embeddedItemsBlock

        !preserveExistingEmbeddedItems -> null

        resolved.assetId != null && !isSentinelTextAssetId(resolved.assetId) -> {
            try {
                NotecardParser.parse(fetchNotecardBytesByAssetId(resolved.assetId)).embeddedItemsBlock
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw java.io.IOException(
                    "Could not load existing notecard before saving to preserve embedded items: ${e.message ?: "unknown error"}",
                    e,
                )
            }
        }

        else -> null
    }
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val reqBody = Llsd.toXml(mapOf("item_id" to resolved.id))
    val step1 = http.post(cap, reqBody.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
    if (!step1.ok) {
        throw java.io.IOException("Notecard update request failed (HTTP ${step1.status}).")
    }
    val m1 = Llsd.parseXml(step1.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed UpdateNotecardAgentInventory response.")
    val uploader = m1["uploader"]?.toString()
    if (uploader.isNullOrBlank()) {
        val err = m1["error"].asLlsdMap()?.get("message")?.toString()
            ?: m1["state"]?.toString()
            ?: "Notecard upload denied by region."
        throw java.io.IOException(err)
    }
    validateUploaderUrl(uploader)
    val payload = NotecardParser.encodeLindenNotecard(plainText, resolvedEmbeddedItemsBlock)
    val step2 = http.post(
        uploader,
        payload,
        "application/octet-stream",
        mapOf("Accept" to "application/llsd+xml"),
        45_000,
    )
    if (!step2.ok) {
        throw java.io.IOException("Notecard upload failed (HTTP ${step2.status}).")
    }
    val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
    val state = m2["state"]?.toString()
    if (state != null && state != "complete") {
        val err = m2["error"].asLlsdMap()?.get("message")?.toString() ?: "Notecard save failed ($state)."
        throw java.io.IOException(err)
    }
    val newAssetId = parseReadableTextAssetId(m2["new_asset"])
    if (newAssetId != null) {
        withContext(Dispatchers.IO) {
            assetDiskCache?.put("notecard_$newAssetId", payload, expectedDirGeneration = expectedDirGen)
        }
        updateInventoryState { st, _ ->
            val list = st.items[resolved.parentId] ?: return@updateInventoryState st
            st.copy(
                items = st.items + (
                    resolved.parentId to list.map { cur ->
                        if (cur.id == resolved.id) cur.copy(assetId = newAssetId).withRecomputedCrc32() else cur
                    }
                    ),
            )
        }
        onNotecardCached?.invoke(newAssetId)
    }
    return newAssetId
}

internal data class UdpInventoryCreationOutcome(
    val item: InventoryItem?,
    val elapsedMs: Long,
    val pollAttempts: Int,
    val retriesSent: Int,
    val lastFolderFetchErrorType: String? = null,
    val targetFolderItemCount: Int = 0,
    val filteredCandidateCount: Int = 0,
    val observedDeliveryEvents: Int = 0,
    val fetchTransport: String = "none",
) {
    fun formatTimeoutContext(): String = buildString {
        append("waited ").append(elapsedMs).append("ms")
        append(", polls=").append(pollAttempts)
        append(", retries=").append(retriesSent)
        append(", folderItems=").append(targetFolderItemCount)
        append(", candidates=").append(filteredCandidateCount)
        append(", deliveryEvents=").append(observedDeliveryEvents)
        append(", fetchTransport=").append(fetchTransport)
        lastFolderFetchErrorType?.let { errorType ->
            append(", lastFolderFetchError=").append(errorType)
        }
    }

    fun sanitizedFolderFetchCause(): java.io.IOException? = lastFolderFetchErrorType?.let { java.io.IOException("Inventory folder fetch failed ($it)") }
}

internal fun ViewerSession.matchCreatedInventoryCandidate(
    items: List<InventoryItem>,
    beforeIds: Set<UUID>,
    assetType: Int,
    invType: Int,
    wearableType: Int,
    name: String,
    rejectNullItemId: Boolean,
    folderId: UUID? = null,
    ownerId: UUID? = null,
): InventoryItem? = matchCreatedInventoryCandidateInternal(
    items = items,
    beforeIds = beforeIds,
    assetType = assetType,
    invType = invType,
    wearableType = wearableType,
    name = name,
    rejectNullItemId = rejectNullItemId,
    folderId = folderId,
    ownerId = ownerId,
)

internal suspend fun ViewerSession.createInventoryItemViaUdp(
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
): InventoryItem? = createInventoryItemViaUdpWithDiagnostics(
    circuit = circuit,
    folderId = folderId,
    assetType = assetType,
    invType = invType,
    wearableType = wearableType,
    name = name,
    description = description,
    nextOwnerMask = nextOwnerMask,
    groupMask = groupMask,
    everyoneMask = everyoneMask,
    recordSyntheticItemId = recordSyntheticItemId,
    rejectNullItemId = rejectNullItemId,
).item

internal suspend fun ViewerSession.createInventoryItemViaUdpWithDiagnostics(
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
): UdpInventoryCreationOutcome = executeCreateInventoryItemViaUdpWithDiagnostics(
    session = this@createInventoryItemViaUdpWithDiagnostics,
    circuit = circuit,
    folderId = folderId,
    assetType = assetType,
    invType = invType,
    wearableType = wearableType,
    name = name,
    description = description,
    nextOwnerMask = nextOwnerMask,
    groupMask = groupMask,
    everyoneMask = everyoneMask,
    recordSyntheticItemId = recordSyntheticItemId,
    rejectNullItemId = rejectNullItemId,
)

/**
 * Create a new notecard in [folderId] via `CreateInventoryItem` (`assetType = 7`, `invType = 7`),
 * refresh the folder to obtain its server-assigned item ID, and optionally upload [bodyText]
 * and any embedded items ([embeddedItemsBlock] or [embeddedItems]).
 */
internal suspend fun ViewerSession.createNotecardAsyncImpl(
    folderId: UUID,
    name: String,
    bodyText: String = "",
    description: String = "",
    embeddedItemsBlock: ByteArray? = null,
    embeddedItems: List<InventoryItem>? = null,
): InventoryItem {
    if (bodyText.isNotEmpty() || embeddedItemsBlock != null || !embeddedItems.isNullOrEmpty()) {
        requireRlvaCanViewNote()
    }
    requireConnected()
    requireNotLibraryFolder(folderId, "Cannot create notecards inside the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.NOTECARD))
    requireNotTrashFolder(folderId, "Cannot create notecards inside Trash.", SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.NOTECARD))
    NotecardParser.requireValidBodyByteLength(bodyText)
    val serializedAttachments = embeddedItems?.let { serializeValidatedNotecardAttachments(it) }
    val resolvedEmbeddedBlock = serializedAttachments ?: embeddedItemsBlock
    val cleanName = name.trim().ifBlank { "New Note" }.take(63)
    val cleanDesc = description.trim().take(127)
    val outcome = createInventoryItemViaUdpWithDiagnostics(
        circuit = circuit!!,
        folderId = folderId,
        assetType = 7,
        invType = 7,
        wearableType = 0,
        name = cleanName,
        description = cleanDesc,
        recordSyntheticItemId = true,
        rejectNullItemId = false,
    )
    val finalItem = outcome.item ?: throw java.io.IOException(
        "Timed out waiting for simulator to create notecard \"$cleanName\" (${outcome.formatTimeoutContext()}). Please try again.",
        outcome.sanitizedFolderFetchCause(),
    )
    if (bodyText.isNotEmpty() || resolvedEmbeddedBlock != null) {
        val newAsset = saveNotecardText(
            item = finalItem,
            plainText = bodyText,
            embeddedItemsBlock = resolvedEmbeddedBlock,
            preserveExistingEmbeddedItems = false,
        )
        if (newAsset != null) {
            return finalItem.copy(assetId = newAsset).withRecomputedCrc32()
        }
    }
    return finalItem
}

private fun ViewerSession.serializeValidatedNotecardAttachments(items: List<InventoryItem>): ByteArray {
    val invState = _inventory.value
    val embedded = items.mapIndexed { index, candidate ->
        val error = NotecardParser.embedEligibilityError(invState, candidate)
        if (error != null) {
            throw IllegalArgumentException(error)
        }
        NotecardParser.fromInventoryItem(candidate, extCharIndex = index)
    }
    return NotecardParser.serializeEmbeddedItems(embedded)
}

/**
 * Create a new LSL script in [folderId] via `CreateInventoryItem` (`assetType = 10`, `invType = 10`,
 * `wearableType = 0`), awaiting the server push with a folder-refresh polling fallback.
 */
internal suspend fun ViewerSession.createScriptAsyncImpl(
    folderId: UUID,
    name: String = "New Script",
    description: String = "",
): InventoryItem {
    requireConnected()
    requireNotLibraryFolder(folderId, "Cannot create scripts inside the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.SCRIPT))
    requireNotTrashFolder(folderId, "Cannot create scripts inside Trash.", SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.SCRIPT))
    val cleanName = name.trim().ifBlank { "New Script" }.take(63)
    val cleanDesc = description.trim().take(127)
    val outcome = createInventoryItemViaUdpWithDiagnostics(
        circuit = circuit!!,
        folderId = folderId,
        assetType = 10,
        invType = 10,
        wearableType = 0,
        name = cleanName,
        description = cleanDesc,
        recordSyntheticItemId = true,
        rejectNullItemId = false,
    )
    return outcome.item ?: throw java.io.IOException(
        "Timed out waiting for simulator to create script \"$cleanName\" (${outcome.formatTimeoutContext()}). Please try again.",
        outcome.sanitizedFolderFetchCause(),
    )
}

/**
 * Create a new wearable item of [wearableType] in [folderId] (or the default Clothing / Body Parts folder
 * when [folderId] is omitted) populated with a default v22 [LLWearable] asset. Does not auto-wear the item.
 */
internal suspend fun ViewerSession.createWearableAsyncImpl(
    wearableType: WearableType,
    folderId: UUID? = null,
    name: String = "New ${wearableType.label}",
    description: String = "",
): InventoryItem {
    requireConnected()
    val targetFolder = resolveWearableTargetFolderId(
        isBodyPart = wearableType.isBodyPart,
        targetFolderId = folderId,
    )
    requireNotLibraryFolder(targetFolder, "Cannot create wearables inside the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.WEARABLE))
    requireNotTrashFolder(targetFolder, "Cannot create wearables inside Trash.", SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.WEARABLE))
    val cleanName = name.trim().ifBlank { "New ${wearableType.label}" }.take(63)
    val cleanDesc = description.trim().take(127)
    val wearable = LLWearable.createDefault(
        wearableType = wearableType,
        name = cleanName,
        description = cleanDesc,
        creatorId = agentId,
        ownerId = agentId,
    )
    val (savedItem, _, _) = persistWearableCopyViaUdp(
        wearableType = wearableType,
        wearableTypeCode = wearableType.code,
        isBodyPart = wearableType.isBodyPart,
        wearable = wearable,
        name = cleanName,
        description = cleanDesc,
        targetFolderId = targetFolder,
    )
    return savedItem
}

internal fun ViewerSession.teleportToLandmarkImpl(assetId: UUID, name: String = "Landmark") {
    requireConnected()
    if (!checkManualTeleportAllowedWhileSeated()) return
    if (!rlva.canTeleportLandmark()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting to landmarks is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLandmarkRestricted))
        return
    }
    recordDepartureForHistory()
    startTeleportSession(name)
    preservedFailedTeleportIsLandmark = true
    scope.launch {
        settleChildren()
        sendTeleportRequest(Messages.teleportLandmark(agentId, sessionId, assetId))
    }
}

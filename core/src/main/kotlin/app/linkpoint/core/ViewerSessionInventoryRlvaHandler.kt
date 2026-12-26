package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_WEARABLES_SYNC_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_SIT_AUTOPILOT_RE_REQUESTS
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.RLVA_REACH_TOLERANCE_METERS
import app.linkpoint.core.ViewerSession.Companion.SIT_AUTOPILOT_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.SIT_ON_GROUND_LATCH_MS
import app.linkpoint.core.ViewerSession.Companion.SIT_REQUEST_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.STAND_UP_LATCH_MS
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.ViewerSession.PendingInventoryCreation
import app.linkpoint.core.ViewerSession.PreparedRlvaSharedFolder
import app.linkpoint.core.ViewerSession.RlvaSitReach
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
import kotlin.math.sqrt

internal class ViewerSessionInventoryRlvaHandler(
    private val session: ViewerSession,
) {
    /**
     * Copies an embedded item from a notecard into the resident's inventory via
     * `CopyInventoryFromNotecard` (Low 265), resolving the default system folder via
     * [defaultFolderForAssetType] when [targetFolderId] is null, and reconciling the new item
     * from `BulkUpdateInventory` or a fallback folder refresh.
     */
    suspend fun copyInventoryFromNotecardAsync(
        notecardItemId: UUID,
        embeddedItem: NotecardEmbeddedItem,
        targetFolderId: UUID? = null,
        objectId: UUID = Messages.NULL_UUID,
        deliveryTimeoutMs: Long = 3_500L,
    ): UUID {
        with(session) {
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
    suspend fun saveNotecardText(
        item: InventoryItem,
        plainText: String,
        embeddedItemsBlock: ByteArray? = null,
        preserveExistingEmbeddedItems: Boolean = true,
        embeddedItems: List<InventoryItem>? = null,
    ): UUID? {
        with(session) {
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
    }

    internal data class UdpInventoryCreationOutcome(
        val item: InventoryItem?,
        val elapsedMs: Long,
        val pollAttempts: Int,
        val retriesSent: Int,
        val lastFolderFetchError: Throwable? = null,
    ) {
        fun formatTimeoutContext(): String = buildString {
            append("waited ").append(elapsedMs).append("ms")
            append(", polls=").append(pollAttempts)
            append(", retries=").append(retriesSent)
            lastFolderFetchError?.let { err ->
                val detail = err.message?.takeIf { it.isNotBlank() } ?: err::class.java.simpleName
                append(", lastFolderFetchError=").append(err::class.java.simpleName).append(": ").append(detail)
            }
        }
    }

    internal fun matchCreatedInventoryCandidate(
        items: List<InventoryItem>,
        beforeIds: Set<UUID>,
        assetType: Int,
        invType: Int,
        wearableType: Int,
        name: String,
        rejectNullItemId: Boolean,
    ): InventoryItem? {
        val baseCandidates = items.filter { candidate ->
            candidate.id !in beforeIds &&
                (!rejectNullItemId || candidate.id != Messages.NULL_UUID) &&
                candidate.assetType == assetType &&
                candidate.invType == invType
        }
        if (baseCandidates.isEmpty()) return null
        val expectedWearableFlag = wearableType and 0xFF
        val typeFiltered = if (expectedWearableFlag != 0) {
            val exactFlags = baseCandidates.filter { (it.flags and 0xFF) == expectedWearableFlag }
            if (exactFlags.isNotEmpty()) {
                exactFlags
            } else {
                baseCandidates.filter { (it.flags and 0xFF) == 0 }
            }
        } else if (invType == 18) {
            // WearableType.SHAPE uses code 0; reject non-zero body-part/clothing slots (e.g. SKIN=1, HAIR=2).
            baseCandidates.filter { (it.flags and 0xFF) == 0 }
        } else {
            baseCandidates
        }
        if (typeFiltered.isEmpty()) return null
        if (name.isNotBlank()) {
            return typeFiltered.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }
        return typeFiltered.firstOrNull()
    }

    suspend fun createInventoryItemViaUdp(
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

    internal suspend fun createInventoryItemViaUdpWithDiagnostics(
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
    ): UdpInventoryCreationOutcome {
        with(session) {
            val startNanos = System.nanoTime()
            val categoryDefaults = defaultCreationPermissions().forAssetTypeCode(assetType)
            val resolvedNextOwnerMask = nextOwnerMask ?: categoryDefaults.nextOwnerMask
            val resolvedGroupMask = (groupMask ?: categoryDefaults.groupMask) and 0xFFFFFFFFL
            val resolvedEveryoneMask = (everyoneMask ?: categoryDefaults.everyoneMask) and 0xFFFFFFFFL
            val beforeIds = _inventory.value.items[folderId].orEmpty().map { it.id }.toSet()
            val replyDeferred = CompletableDeferred<InventoryItem>()
            val registeredPending = ArrayList<PendingInventoryCreation>(2)
            var pollAttemptsExecuted = 0
            var retriesSent = 0
            var lastFolderFetchError: Throwable? = null

            fun sendCreateRequest() {
                val callbackId = nextInventoryCallbackId()
                val txId = UUID.randomUUID()
                val pending = PendingInventoryCreation(
                    callbackId = callbackId,
                    transactionId = txId,
                    syntheticItemId = if (recordSyntheticItemId) txId else Messages.NULL_UUID,
                    folderId = folderId,
                    deferred = replyDeferred,
                )
                registeredPending += pending
                registerPendingCreation(pending)
                recordLocalInventoryTransaction(txId)
                if (recordSyntheticItemId) {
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

            fun findInFolder(): InventoryItem? = matchCreatedInventoryCandidate(
                items = _inventory.value.items[folderId].orEmpty(),
                beforeIds = beforeIds,
                assetType = assetType,
                invType = invType,
                wearableType = wearableType,
                name = name,
                rejectNullItemId = rejectNullItemId,
            )

            // Prefer the direct UpdateCreateInventoryItem server push matched by callbackId/txId.
            var created: InventoryItem? = null
            try {
                sendCreateRequest()
                created = withTimeoutOrNull(udpInventoryCreateTimeoutMs) { replyDeferred.await() }
                // Fallback for simulators that do not push UpdateCreateInventoryItem promptly: refresh the folder.
                if (created == null) {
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
                            }
                            if (created != null) break
                        }
                    }
                }
            } finally {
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
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
            return UdpInventoryCreationOutcome(
                item = resultItem,
                elapsedMs = elapsedMs,
                pollAttempts = pollAttemptsExecuted,
                retriesSent = retriesSent,
                lastFolderFetchError = lastFolderFetchError,
            )
        }
    }

    /**
     * Create a new notecard in [folderId] via `CreateInventoryItem` (`assetType = 7`, `invType = 7`),
     * refresh the folder to obtain its server-assigned item ID, and optionally upload [bodyText]
     * and any embedded items ([embeddedItemsBlock] or [embeddedItems]).
     */
    suspend fun createNotecardAsync(
        folderId: UUID,
        name: String,
        bodyText: String = "",
        description: String = "",
        embeddedItemsBlock: ByteArray? = null,
        embeddedItems: List<InventoryItem>? = null,
    ): InventoryItem {
        with(session) {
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
                outcome.lastFolderFetchError,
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
    }

    private fun serializeValidatedNotecardAttachments(items: List<InventoryItem>): ByteArray {
        with(session) {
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
    }

    /**
     * Create a new LSL script in [folderId] via `CreateInventoryItem` (`assetType = 10`, `invType = 10`,
     * `wearableType = 0`), awaiting the server push with a folder-refresh polling fallback.
     */
    suspend fun createScriptAsync(
        folderId: UUID,
        name: String = "New Script",
        description: String = "",
    ): InventoryItem {
        with(session) {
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
                outcome.lastFolderFetchError,
            )
        }
    }

    /**
     * Create a new wearable item of [wearableType] in [folderId] (or the default Clothing / Body Parts folder
     * when [folderId] is omitted) populated with a default v22 [LLWearable] asset. Does not auto-wear the item.
     */
    suspend fun createWearableAsync(
        wearableType: WearableType,
        folderId: UUID? = null,
        name: String = "New ${wearableType.label}",
        description: String = "",
    ): InventoryItem {
        with(session) {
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
    }

    fun teleportToLandmark(assetId: UUID, name: String = "Landmark") {
        with(session) {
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
    }

    fun dispatchRlvaEffects(effects: List<RlvaEffect>) {
        with(session) {
            val c = circuit ?: return
            for (eff in effects) {
                when (eff) {
                    is RlvaEffect.ReplyOnChannel -> c.send(Messages.chatFromViewer(agentId, sessionId, eff.message, 1, eff.channel))

                    is RlvaEffect.ForceSit -> {
                        requestSitInternal(eff.targetId, Vec3.ZERO, rlvaForced = true)
                    }

                    RlvaEffect.ForceSitGround -> {
                        val _ = sitOnGroundInternal(rlvaForced = true)
                    }

                    RlvaEffect.ForceUnsit -> {
                        val _ = standUpInternal()
                    }

                    is RlvaEffect.ForceYaw -> {
                        applySessionBodyYaw(eff.yawRadians)
                        sendAgentUpdate()
                    }

                    is RlvaEffect.ForceTeleport -> {
                        val _ = forceTeleportByRegionHandle(
                            regionHandle = eff.regionHandle,
                            localX = eff.localX,
                            localY = eff.localY,
                            localZ = eff.localZ,
                        )
                    }

                    is RlvaEffect.QuerySharedFolder,
                    is RlvaEffect.FindSharedFolder,
                    is RlvaEffect.AttachSharedFolder,
                    is RlvaEffect.DetachSharedFolder,
                    is RlvaEffect.ForceDetachAttachments,
                    is RlvaEffect.ForceRemoveOutfit,
                    is RlvaEffect.ForceDetachSelf,
                    is RlvaEffect.QueryAttachments,
                    is RlvaEffect.QueryOutfit,
                    -> {
                        rlvaSharedEffectsChannel?.trySend(eff)
                    }
                }
            }
        }
    }

    suspend fun processRlvaSharedEffectsLoop(channel: Channel<RlvaEffect>) {
        with(session) {
            for (eff in channel) {
                val c = circuit ?: continue
                try {
                    when (eff) {
                        is RlvaEffect.QuerySharedFolder -> {
                            hydrateSharedFolderPath(eff.subPath, includeDescendants = eff.includeWornState)
                            if (eff.includeWornState) {
                                ensureCurrentOutfitFolderLoaded()
                            }
                            val reply = rlva.querySharedFolderReply(
                                inv = _inventory.value,
                                subPath = eff.subPath,
                                includeWornState = eff.includeWornState,
                                wornItemIds = wornItemIdsSnapshot(),
                            )
                            c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
                        }

                        is RlvaEffect.FindSharedFolder -> {
                            var matchPath = rlva.findSharedFolderPath(_inventory.value, eff.criteria)
                            if (matchPath.isEmpty()) {
                                hydrateSharedFolderPath("", includeDescendants = true)
                                matchPath = rlva.findSharedFolderPath(_inventory.value, eff.criteria)
                            }
                            c.send(Messages.chatFromViewer(agentId, sessionId, matchPath, 1, eff.channel))
                        }

                        is RlvaEffect.AttachSharedFolder -> dispatchRlvaSharedAttach(eff)

                        is RlvaEffect.DetachSharedFolder -> dispatchRlvaSharedDetach(eff)

                        is RlvaEffect.ForceDetachAttachments -> dispatchRlvaForceDetach(eff)

                        is RlvaEffect.ForceRemoveOutfit -> dispatchRlvaForceRemoveOutfit(eff)

                        is RlvaEffect.ForceDetachSelf -> dispatchRlvaForceDetachSelf(eff)

                        is RlvaEffect.QueryAttachments -> dispatchRlvaQueryAttachments(c, eff)

                        is RlvaEffect.QueryOutfit -> dispatchRlvaQueryOutfit(c, eff)

                        else -> Unit
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Fail safely so an inventory/network error never crashes ViewerSession or stops later #RLV commands.
                }
            }
        }
    }

    suspend fun ensureInventoryFoldersLoaded(folderIds: Collection<UUID>): Boolean {
        with(session) {
            val loaded = _inventory.value.loaded
            val unloadedIds = folderIds.distinct().filter { it !in loaded }
            if (unloadedIds.isEmpty()) return true
            if (_state.value != ConnectionState.CONNECTED) return false
            if (_capabilities.value.isEmpty()) {
                awaitCapabilitiesIfPending(timeoutMs = minOf(3_000L, folderFetchCapWaitTimeoutMs))
            }
            return try {
                fetchInventoryFolders(unloadedIds)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }
        }
    }

    private suspend fun ensureCurrentOutfitFolderLoaded() {
        with(session) {
            var cofId = currentOutfitFolderId()
            if (cofId == null) {
                val rootId = _inventory.value.rootId ?: return
                ensureInventoryFolderLoaded(rootId)
                cofId = currentOutfitFolderId() ?: return
            }
            ensureInventoryFolderLoaded(cofId)
        }
    }

    private suspend fun hydrateSharedFolderPath(
        subPath: String,
        includeDescendants: Boolean,
    ): InventoryFolder? {
        with(session) {
            var rlvRoot = rlva.findSharedRootFolder(_inventory.value)
            if (rlvRoot == null) {
                val rootId = _inventory.value.rootId ?: return null
                if (rootId !in _inventory.value.loaded) {
                    ensureInventoryFolderLoaded(rootId)
                }
                rlvRoot = rlva.findSharedRootFolder(_inventory.value) ?: return null
            }
            val segments = subPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
            var current: InventoryFolder = rlvRoot
            for (seg in segments) {
                if (seg.startsWith(".")) return null
                var next = _inventory.value.folders.values.firstOrNull {
                    it.parentId == current.id && !it.name.startsWith(".") && it.name.equals(seg, ignoreCase = true)
                }
                if (next == null && current.id !in _inventory.value.loaded) {
                    ensureInventoryFolderLoaded(current.id)
                    next = _inventory.value.folders.values.firstOrNull {
                        it.parentId == current.id && !it.name.startsWith(".") && it.name.equals(seg, ignoreCase = true)
                    }
                }
                if (next == null) return null
                current = next
            }
            if (!includeDescendants) {
                ensureInventoryFolderLoaded(current.id)
                return current
            }
            val expanded = HashSet<UUID>()
            val discovered = LinkedHashSet<UUID>()
            discovered += current.id
            var frontier = listOf(current.id)
            while (frontier.isNotEmpty()) {
                // Walk currently known visible descendants from the frontier in level-order (BFS) so
                // folders already present in inventory-skeleton pack densely into bounded batches,
                // while still discovering any newly revealed subfolders in subsequent level-order waves.
                val wave = ArrayList<UUID>()
                val bfs = ArrayDeque<UUID>()
                for (id in frontier) {
                    bfs.addLast(id)
                }
                val invSnapshot = _inventory.value
                while (bfs.isNotEmpty()) {
                    val id = bfs.removeFirst()
                    if (!expanded.add(id)) continue
                    wave += id
                    for (child in rlva.visibleSharedSubfolders(invSnapshot, id)) {
                        if (discovered.add(child.id)) {
                            bfs.addLast(child.id)
                        }
                    }
                }
                val loadedSnapshot = _inventory.value.loaded
                val unloadedIds = wave.filter { it !in loadedSnapshot }
                if (unloadedIds.isNotEmpty()) {
                    ensureInventoryFoldersLoaded(unloadedIds)
                }
                val updatedInv = _inventory.value
                val nextFrontier = ArrayList<UUID>()
                for (id in wave) {
                    for (child in rlva.visibleSharedSubfolders(updatedInv, id)) {
                        if (discovered.add(child.id)) {
                            nextFrontier += child.id
                        }
                    }
                }
                frontier = nextFrontier
            }
            return current
        }
    }

    /**
     * Suspends until the simulator delivers initial `AgentWearablesUpdate` (marking
     * [WornWearablesStore.wearablesSynced] true), or until [timeoutMs] elapses.
     *
     * Sends `AgentWearablesRequest` once if not yet sent. Returns `true` when wearables are
     * synced, or `false` if not connected, [timeoutMs] <= 0 (when not already synced), or the
     * timeout expires before sync completes.
     */
    suspend fun awaitWearablesSynced(timeoutMs: Long = DEFAULT_WEARABLES_SYNC_TIMEOUT_MS): Boolean {
        with(session) {
            if (wornWearablesStore.isSyncedFromServer) return true
            if (!isConnectedForOutfitAction()) return false
            if (timeoutMs <= 0L) return false
            return awaitWearablesSyncedFromServer(timeoutMs)
        }
    }

    private suspend fun awaitWearablesSyncedFromServer(timeoutMs: Long = session.rlvaWearablesSyncTimeoutMs): Boolean {
        with(session) {
            if (wornWearablesStore.isSyncedFromServer) return true
            if (wearablesRequestSent.compareAndSet(false, true)) {
                circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
            }
            if (wornWearablesStore.isSyncedFromServer) return true
            return withTimeoutOrNull(timeoutMs) {
                val _ = wearablesSynced.first { it }
                true
            } == true
        }
    }

    private suspend fun dispatchRlvaSharedAttach(eff: RlvaEffect.AttachSharedFolder) {
        with(session) {
            withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                dispatchRlvaSharedAttachLocked(eff)
            }
        }
    }

    suspend fun prepareRlvaSharedFolderLocked(
        subPath: String,
        recursive: Boolean,
        isFolderAllowed: (String) -> Boolean,
    ): PreparedRlvaSharedFolder? {
        with(session) {
            if (!isConnectedForOutfitAction()) return null
            hydrateSharedFolderPath(subPath, includeDescendants = recursive)
            if (!isConnectedForOutfitAction()) return null
            ensureCurrentOutfitFolderLoaded()
            if (!isConnectedForOutfitAction()) return null
            val initialEntries = rlva.collectSharedFolderItems(_inventory.value, subPath, recursive)
            if (initialEntries.isEmpty()) return null

            val linkItems = initialEntries.mapNotNull { (_, item) -> item.takeIf { it.assetType == AT_LINK } }
            if (linkItems.isNotEmpty()) {
                try {
                    val _ = withTimeoutOrNull(rlvaLinkFetchTimeoutMs) {
                        ensureLinkTargetsLoaded(linkItems)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort target prefetch; unresolved wearable links fail closed below.
                }
                if (!isConnectedForOutfitAction()) return null
            }

            val inv = _inventory.value
            val entries = rlva.collectSharedFolderItems(inv, subPath, recursive)
            if (entries.isEmpty()) return null

            val allowedEntries = entries.filter { (folderPath, _) -> isFolderAllowed(folderPath) }
            if (allowedEntries.isEmpty()) return null

            val hasWearableCandidate = allowedEntries.any { (_, rawItem) ->
                resolveWearableSlot(rawItem, inv) != null || inv.isUnresolvedAmbiguousWearableLink(rawItem)
            }
            val wearablesReady = if (hasWearableCandidate) {
                val synced = awaitWearablesSyncedFromServer()
                if (!isConnectedForOutfitAction()) return null
                synced
            } else {
                wornWearablesStore.isSyncedFromServer
            }

            return PreparedRlvaSharedFolder(
                inventory = inv,
                allowedEntries = allowedEntries,
                wearablesReady = wearablesReady,
            )
        }
    }

    private suspend fun dispatchRlvaSharedAttachLocked(eff: RlvaEffect.AttachSharedFolder) {
        with(session) {
            val prepared = prepareRlvaSharedFolderLocked(
                subPath = eff.subPath,
                recursive = eff.recursive,
                isFolderAllowed = rlva::canAttachSharedFolder,
            ) ?: return
            val c = circuit ?: return
            val inv = prepared.inventory
            val allowedEntries = prepared.allowedEntries
            val wearablesReady = prepared.wearablesReady

            val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
            for ((slot, layers) in wornWearables.value) {
                if (layers.isNotEmpty()) updatedWearables[slot] = layers.toMutableList()
            }
            var wearablesChanged = false
            val touchedWearableSlots = HashSet<WearableType>()
            var limitNotified = false
            val itemsToLink = ArrayList<InventoryItem>()
            val replacedItemIds = LinkedHashSet<UUID>()
            val clearedWearableSlots = HashSet<WearableType>()

            val wearableCandidates = ArrayList<Triple<WearableType, InventoryItem, InventoryItem>>()
            val attachmentCandidates = ArrayList<Pair<String, InventoryItem>>()
            for ((folderPath, rawItem) in allowedEntries) {
                val slot = resolveWearableSlot(rawItem, inv)
                when {
                    slot != null -> {
                        if (wearablesReady) {
                            val resolved = inv.resolveItem(rawItem)
                            wearableCandidates += Triple(slot, rawItem, resolved)
                        }
                    }

                    inv.isUnresolvedAmbiguousWearableLink(rawItem) -> {
                        // Fail closed on unresolved zero-flag wearable links that are not already worn.
                        continue
                    }

                    inv.effectiveAssetType(rawItem) == 6 || inv.effectiveAssetType(rawItem) == 49 -> {
                        attachmentCandidates += folderPath to rawItem
                    }
                }
            }

            val orderedWearableCandidates = WearableLayerOrderCodec.sortBySlotOrder(
                entries = wearableCandidates,
                slotOf = { it.first },
                descriptionOf = { (slot, rawItem, resolved) ->
                    rawItem.description.takeIf { WearableLayerOrderCodec.parseForSlot(it, slot) != null }
                        ?: resolved.description
                },
            )
            for ((slot, rawItem, resolved) in orderedWearableCandidates) {
                val targetId = inv.linkTargetId(rawItem)
                if (targetId == Messages.NULL_UUID) continue
                val existingList = updatedWearables[slot].orEmpty()
                val resolvedAssetId = if (resolved.assetType == AT_LINK) {
                    allWornWearables().firstOrNull { it.itemId == targetId }?.assetId?.takeUnless { it == Messages.NULL_UUID }
                } else {
                    resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                }
                val matchingExisting = existingList.firstOrNull { it.itemId == targetId }
                val effectiveAssetId = resolvedAssetId
                    ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                    ?: continue

                val layerName = slot.rlvaName
                val shouldClearSlot = if (slot.allowsMultipleLayers) {
                    eff.replaceExisting && slot !in clearedWearableSlots
                } else {
                    true
                }
                val replacedIds = if (shouldClearSlot) {
                    existingList.map { it.itemId }.filter { it != targetId }
                } else {
                    emptyList()
                }
                if (!rlva.canAddOutfitLayer(layerName) || (replacedIds.isNotEmpty() && !rlva.canRemoveOutfitLayer(layerName))) {
                    continue
                }
                val alreadyInSlot = existingList.any { it.itemId == targetId }
                val currentTotal = updatedWearables.values.sumOf { it.size }
                val newTotal = currentTotal - replacedIds.size + if (alreadyInSlot) 0 else 1
                if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                    if (!limitNotified) {
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                                typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                                expectedUserError = true,
                            ),
                        )
                        limitNotified = true
                    }
                    continue
                }
                replacedItemIds += replacedIds
                val _ = replacedItemIds.remove(targetId)
                if (!slot.allowsMultipleLayers && replacedIds.isNotEmpty()) {
                    val replacedIdSet = replacedIds.toHashSet()
                    val _ = itemsToLink.removeAll { inv.linkTargetId(it) in replacedIdSet }
                }
                val newWorn = WornWearable(
                    wearableType = slot,
                    itemId = targetId,
                    assetId = effectiveAssetId,
                    name = resolved.name.ifBlank { rawItem.name }.ifBlank { slot.label },
                )
                if (shouldClearSlot) {
                    updatedWearables[slot] = mutableListOf(newWorn)
                    if (slot.allowsMultipleLayers) {
                        clearedWearableSlots += slot
                    }
                } else {
                    val bucket = updatedWearables.getOrPut(slot) { mutableListOf() }
                    val existingIdx = bucket.indexOfFirst { it.itemId == targetId }
                    if (existingIdx >= 0) {
                        bucket[existingIdx] = newWorn
                    } else {
                        bucket += newWorn
                    }
                }
                wearablesChanged = true
                val _ = touchedWearableSlots.add(slot)
                itemsToLink += resolved
            }

            val clearedAttachmentPoints = HashSet<Int>()
            data class ResolvedAttachmentCandidate(
                val item: InventoryItem,
                val targetId: UUID,
                val itemIds: Set<UUID>,
                val resolvedKnownPt: Int?,
            )
            val resolvedAttachments = ArrayList<ResolvedAttachmentCandidate>()
            val batchIdsByPoint = HashMap<Int, MutableSet<UUID>>()
            for ((folderPath, rawItem) in attachmentCandidates) {
                val item = resolveLinkedItem(rawItem, inv)
                val targetId = inv.linkTargetId(item)
                val itemIds = setOf(targetId, rawItem.id, item.id)
                if (!attachmentRlvaGate.canAttachSharedItem(folderPath, itemIds, replaceExisting = eff.replaceExisting).isAllowed) continue
                val resolvedKnownPt = attachmentStateReconciler.resolveKnownPointId(itemIds, scene, selfId)
                if (resolvedKnownPt != null) {
                    batchIdsByPoint.getOrPut(resolvedKnownPt) { LinkedHashSet() } += itemIds
                }
                resolvedAttachments += ResolvedAttachmentCandidate(
                    item = item,
                    targetId = targetId,
                    itemIds = itemIds,
                    resolvedKnownPt = resolvedKnownPt,
                )
            }
            val optimisticCofAddIds = LinkedHashSet<UUID>()
            try {
                val unknownPointAttachments = ArrayList<ResolvedAttachmentCandidate>()
                for (candidate in resolvedAttachments) {
                    val resolvedKnownPt = candidate.resolvedKnownPt
                    if (resolvedKnownPt != null) {
                        val shouldReplacePoint = eff.replaceExisting && resolvedKnownPt !in clearedAttachmentPoints
                        val displacedIds = if (shouldReplacePoint) {
                            findDisplacedAttachmentItemIds(
                                resolvedKnownPt,
                                excludeIds = batchIdsByPoint[resolvedKnownPt] ?: candidate.itemIds,
                            )
                        } else {
                            emptySet()
                        }
                        val wireAttachmentPt = if (shouldReplacePoint) {
                            clearedAttachmentPoints += resolvedKnownPt
                            resolvedKnownPt
                        } else {
                            resolvedKnownPt or Messages.ATTACHMENT_ADD_FLAG
                        }
                        c.send(
                            buildSingleAttachmentRezPacket(
                                itemId = candidate.targetId,
                                resolved = candidate.item,
                                attachmentPt = wireAttachmentPt,
                            ),
                        )
                        attachmentStateReconciler.recordAttach(
                            itemIds = candidate.itemIds,
                            attachmentPt = resolvedKnownPt,
                            replacedIds = displacedIds,
                            optimisticCofAddItemId = candidate.targetId,
                            recordReplacedOptimisticCofRemoval = true,
                        )
                        if (candidate.targetId != Messages.NULL_UUID) {
                            optimisticCofAddIds += candidate.targetId
                        }
                        if (displacedIds.isNotEmpty()) {
                            replacedItemIds += displacedIds
                        }
                        val _ = replacedItemIds.removeAll(candidate.itemIds)
                        itemsToLink += candidate.item
                    } else {
                        unknownPointAttachments += candidate
                    }
                }
                if (unknownPointAttachments.size == 1) {
                    val single = unknownPointAttachments.first()
                    val wireAttachmentPt = if (eff.replaceExisting) 0 else Messages.ATTACHMENT_ADD_FLAG
                    c.send(
                        buildSingleAttachmentRezPacket(
                            itemId = single.targetId,
                            resolved = single.item,
                            attachmentPt = wireAttachmentPt,
                        ),
                    )
                    attachmentStateReconciler.recordAttach(
                        itemIds = single.itemIds,
                        attachmentPt = wireAttachmentPt,
                        replacedIds = emptySet(),
                        optimisticCofAddItemId = single.targetId,
                        recordReplacedOptimisticCofRemoval = true,
                    )
                    if (single.targetId != Messages.NULL_UUID) {
                        optimisticCofAddIds += single.targetId
                    }
                    val _ = replacedItemIds.removeAll(single.itemIds)
                    itemsToLink += single.item
                } else if (unknownPointAttachments.size > 1) {
                    val wireAttachmentPt = if (eff.replaceExisting) 0 else Messages.ATTACHMENT_ADD_FLAG
                    val batchPendingIds = LinkedHashSet<UUID>()
                    val batchOptimisticCofAddIds = LinkedHashSet<UUID>()
                    val rezItems = unknownPointAttachments.map { pending ->
                        batchPendingIds += pending.itemIds
                        if (pending.targetId != Messages.NULL_UUID) {
                            batchOptimisticCofAddIds += pending.targetId
                        }
                        val _ = replacedItemIds.removeAll(pending.itemIds)
                        itemsToLink += pending.item
                        Messages.AttachmentRezItem(
                            itemId = pending.targetId,
                            ownerId = pending.item.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                            attachmentPt = wireAttachmentPt,
                            itemFlags = pending.item.flags.toLong(),
                            groupMask = pending.item.groupMask,
                            everyoneMask = pending.item.everyoneMask,
                            nextOwnerMask = pending.item.nextOwnerMask,
                            name = pending.item.name,
                            description = pending.item.description,
                        )
                    }
                    optimisticCofAddIds += batchOptimisticCofAddIds
                    attachmentStateReconciler.recordBatchPendingAttach(
                        itemIds = batchPendingIds,
                        scene = scene,
                        selfId = selfId,
                        resolveTargetId = { id -> inv.findItem(id)?.let { inv.linkTargetId(it) } ?: id },
                        optimisticCofAddItemIds = batchOptimisticCofAddIds,
                    )
                    for (pkt in Messages.rezMultipleAttachmentsFromInvChunked(agentId, sessionId, rezItems, firstDetachAll = false)) {
                        c.send(pkt)
                    }
                }

                val initialLayerPlan = WearableLayerOrderPlanner.plan(updatedWearables)
                var stackableOrderDescriptions = initialLayerPlan.descriptionsByTargetId
                var committedStackableOrder = if (wearablesChanged) initialLayerPlan.orderedTargetIdsBySlot else emptyMap()
                val _ = runGuardedWearableLayerOrderMutation(
                    stackableOrderBySlot = committedStackableOrder,
                    guardLayerOrder = wearablesChanged && committedStackableOrder.isNotEmpty(),
                    triggerSync = true,
                    timeoutMs = rlvaCofSyncTimeoutMs,
                    swallowCofErrors = true,
                    mutateLocalState = {
                        if (wearablesChanged) {
                            val snapshot = commitWearableUpdateAndTransmit(
                                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(
                                    forcedFullSlots = touchedWearableSlots,
                                ),
                            ) { current ->
                                val merged = LinkedHashMap(current)
                                for (slot in touchedWearableSlots) {
                                    val layers = updatedWearables[slot].orEmpty()
                                    if (layers.isEmpty()) merged.remove(slot) else merged[slot] = layers.toList()
                                }
                                merged
                            }
                            val committedPlan = WearableLayerOrderPlanner.plan(snapshot)
                            stackableOrderDescriptions = committedPlan.descriptionsByTargetId
                            committedStackableOrder = committedPlan.orderedTargetIdsBySlot
                        }
                    },
                    shouldRunCofSync = { itemsToLink.isNotEmpty() || replacedItemIds.isNotEmpty() },
                    onSkippedCofSync = {
                        if (wearablesChanged) {
                            syncAppearanceToGrid()
                        }
                    },
                    cofMutation = {
                        val added = cofCoordinator.syncAddItems(
                            itemsToLink = itemsToLink,
                            replacedItemIds = replacedItemIds,
                            wearableOrderDescriptions = stackableOrderDescriptions,
                        )
                        added && wearablesChanged
                    },
                    resolveStackableOrderAfterMutation = { committedStackableOrder },
                )
            } finally {
                attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
            }
        }
    }

    fun buildSingleAttachmentRezPacket(
        itemId: UUID,
        resolved: InventoryItem,
        attachmentPt: Int,
    ): Outgoing = with(session) {
        Messages.rezSingleAttachmentFromInv(
            agentId = agentId,
            sessionId = sessionId,
            itemId = itemId,
            ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
            attachmentPt = attachmentPt,
            itemFlags = resolved.flags,
            groupMask = resolved.groupMask,
            everyoneMask = resolved.everyoneMask,
            nextOwnerMask = resolved.nextOwnerMask,
            name = resolved.name,
            description = resolved.description,
        )
    }

    private suspend fun dispatchRlvaSharedDetach(eff: RlvaEffect.DetachSharedFolder) {
        with(session) {
            withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                dispatchRlvaSharedDetachLocked(eff)
            }
        }
    }

    private suspend fun dispatchRlvaSharedDetachLocked(eff: RlvaEffect.DetachSharedFolder) {
        with(session) {
            val prepared = prepareRlvaSharedFolderLocked(
                subPath = eff.subPath,
                recursive = eff.recursive,
                isFolderAllowed = rlva::canDetachSharedFolder,
            ) ?: return
            val c = circuit ?: return
            val inv = prepared.inventory
            val allowedEntries = prepared.allowedEntries
            val wearablesReady = prepared.wearablesReady

            val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
            if (wearablesReady) {
                for ((slot, layers) in wornWearables.value) {
                    if (layers.isNotEmpty()) updatedWearables[slot] = layers.toMutableList()
                }
            }
            var wearablesChanged = false
            var rlvaReleased = false
            val detachedTargetIds = LinkedHashSet<UUID>()
            val modifiedStackableSlots = LinkedHashSet<WearableType>()

            for ((folderPath, rawItem) in allowedEntries) {
                val item = resolveLinkedItem(rawItem, inv)
                val targetId = inv.linkTargetId(item)
                if (wearablesReady) {
                    val matchedSlot = updatedWearables.entries.firstOrNull { (_, layers) ->
                        layers.any { it.itemId == item.id || it.itemId == targetId || it.itemId == rawItem.id }
                    }
                    if (matchedSlot != null) {
                        val slot = matchedSlot.key
                        if (slot.isBodyPart || !rlva.canRemoveOutfitLayer(slot.rlvaName)) continue
                        val removedLayers = matchedSlot.value.filter { it.itemId == item.id || it.itemId == targetId || it.itemId == rawItem.id }
                        matchedSlot.value.removeAll { it.itemId == item.id || it.itemId == targetId || it.itemId == rawItem.id }
                        if (matchedSlot.value.isEmpty()) {
                            updatedWearables.remove(slot)
                        } else if (slot.allowsMultipleLayers && removedLayers.isNotEmpty()) {
                            modifiedStackableSlots += slot
                        }
                        wearablesChanged = true
                        for (removed in removedLayers) {
                            detachedTargetIds += removed.itemId
                        }
                        detachedTargetIds += targetId
                        detachedTargetIds += rawItem.id
                        detachedTargetIds += item.id
                        continue
                    }
                }
                val effType = inv.effectiveAssetType(item)
                if (effType == 6 || effType == 49) {
                    if (!attachmentRlvaGate.canDetachSharedItem(folderPath, rawItem.id, targetId).isAllowed) {
                        continue
                    }
                    c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
                    val idsToClear = expandAttachmentItemIds(setOf(rawItem.id, item.id, targetId))
                    attachmentRlvaGate.releaseDetachedItem(rawItem.id, targetId)
                    attachmentStateReconciler.recordDetach(idsToClear, recordOptimisticCofRemoval = true)
                    rlvaReleased = true
                    detachedTargetIds += idsToClear
                } else if (wearablesReady) {
                    if (inv.isUnresolvedAmbiguousWearableLink(rawItem)) {
                        // Fail closed on unresolved zero-flag wearable links that did not match a synced worn slot,
                        // so mandatory SHAPE body parts are never treated as removable clothing.
                        continue
                    }
                    val slot = resolveWearableSlot(item, inv)
                    if (slot != null && !slot.isBodyPart && rlva.canRemoveOutfitLayer(slot.rlvaName)) {
                        detachedTargetIds += targetId
                        detachedTargetIds += rawItem.id
                        detachedTargetIds += item.id
                    }
                }
            }
            if (rlvaReleased && rlva.enabled) {
                _rlvaRestrictions.value = rlva.activeRestrictions()
                _rlvaVisionSphere.value = rlva.visionSphereState()
            }
            val initialSnapshot = updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
            var committedStackableOrder = if (wearablesChanged) {
                buildStackableOrderBySlot(initialSnapshot, modifiedStackableSlots)
            } else {
                emptyMap()
            }
            val cofId = if (detachedTargetIds.isNotEmpty()) currentOutfitFolderId() else null
            val staleLinks = findStaleCofLinkIds(cofId, detachedTargetIds)
            val _ = runGuardedWearableLayerOrderMutation(
                stackableOrderBySlot = committedStackableOrder,
                guardLayerOrder = wearablesChanged && committedStackableOrder.isNotEmpty(),
                triggerSync = true,
                swallowCofErrors = true,
                mutateLocalState = {
                    if (wearablesChanged) {
                        val snapshot = commitWearableUpdateAndTransmit(
                            invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
                        ) { current ->
                            val merged = LinkedHashMap<WearableType, List<WornWearable>>(current.size)
                            for ((slot, layers) in current) {
                                if (layers.isEmpty()) continue
                                if (slot.isBodyPart || !rlva.canRemoveOutfitLayer(slot.rlvaName)) {
                                    merged[slot] = layers
                                } else {
                                    val kept = layers.filterNot { it.itemId in detachedTargetIds }
                                    if (kept.isNotEmpty()) {
                                        merged[slot] = kept
                                    }
                                }
                            }
                            merged
                        }
                        committedStackableOrder = buildStackableOrderBySlot(snapshot, modifiedStackableSlots)
                    }
                },
                shouldRunCofSync = { cofId != null && staleLinks.isNotEmpty() },
                onSkippedCofSync = {
                    if (wearablesChanged) {
                        syncAppearanceToGrid()
                    }
                },
                cofMutation = { removeStaleCofLinks(cofId, staleLinks) },
                resolveStackableOrderAfterMutation = { committedStackableOrder },
            )
        }
    }

    private suspend fun dispatchRlvaForceDetach(eff: RlvaEffect.ForceDetachAttachments) {
        with(session) {
            withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                dispatchRlvaForceDetachLocked(eff)
            }
        }
    }

    private suspend fun dispatchRlvaForceDetachLocked(eff: RlvaEffect.ForceDetachAttachments) {
        with(session) {
            val c = circuit ?: return
            val targetPointId = if (eff.pointName.isNotEmpty()) {
                WornAttachmentTracker.pointIdForName(eff.pointName) ?: return
            } else {
                null
            }
            ensureCurrentOutfitFolderLoaded()
            if (!isConnectedForOutfitAction()) return

            val inv = _inventory.value
            val cofId = currentOutfitFolderId()
            val wornWearableIds = allWornWearables().map { it.itemId }.toSet()
            val selfObj = scene.findByFullId(agentId)

            val sceneLocalIdsToDetach = ArrayList<Long>()
            val sceneSeenLocalIds = HashSet<Long>()
            val sceneResolvedItemIds = HashSet<UUID>()
            val tempSceneItemIds = HashSet<UUID>()
            val optimisticSceneFullIds = LinkedHashSet<UUID>()
            val lockedItemIds = HashSet<UUID>()
            val detachedTargetIds = LinkedHashSet<UUID>()
            val rlvaReleaseIds = LinkedHashSet<UUID>()

            fun considerSceneRoot(root: SimObject) {
                val isOptimisticallyDetached =
                    (root.fullId != null && attachmentStateReconciler.isRecentlyDetached(root.fullId)) ||
                        (root.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(root.attachItemId))
                if (isOptimisticallyDetached) return
                if (!attachmentRlvaGate.canDetachSceneObject(root.localId, eff.pointName, ignoreGlobalRemAttach = true).isAllowed) {
                    root.attachItemId?.let { lockedItemIds += it }
                    root.fullId?.let { lockedItemIds += it }
                    return
                }
                if (sceneSeenLocalIds.add(root.localId)) {
                    sceneLocalIdsToDetach += root.localId
                    root.fullId?.let { optimisticSceneFullIds += it }
                    if (root.isTemporaryOnRez) {
                        root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                            tempSceneItemIds += it
                            rlvaReleaseIds += it
                        }
                    } else {
                        root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                            sceneResolvedItemIds += it
                            detachedTargetIds += it
                        }
                        root.fullId?.let {
                            sceneResolvedItemIds += it
                            detachedTargetIds += it
                        }
                    }
                    rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(root, root))
                }
            }

            if (selfObj != null) {
                if (targetPointId == null) {
                    // Bare @detach=force / @remattach=force detaches all unlocked body attachments (excluding HUDs).
                    for (obj in scene.bodyAttachmentsOf(selfObj.localId)) {
                        if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
                        if (AttachmentPoint.isHud(obj.attachmentPoint)) continue
                        considerSceneRoot(obj)
                    }
                } else if (AttachmentPoint.isHud(targetPointId)) {
                    for (hud in scene.wornHudCandidates(selfObj.localId)) {
                        if (hud.parentId == selfObj.localId && hud.attachmentPoint == targetPointId) {
                            considerSceneRoot(hud)
                        }
                    }
                } else {
                    for (obj in scene.bodyAttachmentsOf(selfObj.localId)) {
                        if (obj.parentId == selfObj.localId && obj.attachmentPoint == targetPointId) {
                            considerSceneRoot(obj)
                        }
                    }
                }
            }

            val fallbackItemIdsToDetach = ArrayList<UUID>()
            val fallbackSeenTargets = HashSet<UUID>()

            fun considerFallbackItem(rawId: UUID, targetId: UUID, resolvedPointId: Int?) {
                if (targetId == Messages.NULL_UUID) return
                if (rawId in tempSceneItemIds || targetId in tempSceneItemIds) return
                if (rawId in sceneResolvedItemIds || targetId in sceneResolvedItemIds) {
                    detachedTargetIds += rawId
                    detachedTargetIds += targetId
                    return
                }
                if (attachmentStateReconciler.isRecentlyDetached(rawId) || attachmentStateReconciler.isRecentlyDetached(targetId)) {
                    return
                }
                if (rawId in lockedItemIds || targetId in lockedItemIds) return
                if (targetId in fallbackSeenTargets) return

                if (targetPointId != null) {
                    if (resolvedPointId != targetPointId) return
                } else if (WornAttachmentTracker.classifyPointId(resolvedPointId) != AttachmentSlotKind.BODY) {
                    return
                }

                if (!attachmentRlvaGate.canDetachInventoryItem(rawId, targetId, eff.pointName, ignoreGlobalRemAttach = true).isAllowed) {
                    lockedItemIds += rawId
                    lockedItemIds += targetId
                    return
                }
                if (fallbackSeenTargets.add(targetId)) {
                    fallbackItemIdsToDetach += targetId
                    detachedTargetIds += rawId
                    detachedTargetIds += targetId
                    rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(rawId, targetId, includeNameFallback = true))
                }
            }

            if (cofId != null) {
                for (item in inv.items[cofId].orEmpty()) {
                    if (item.assetType == AT_LINK_FOLDER) continue
                    if (!inv.isAttachableItem(item)) continue
                    val targetId = inv.linkTargetId(item)
                    if (item.id in wornWearableIds ||
                        targetId in wornWearableIds ||
                        (item.assetId != null && item.assetId in wornWearableIds) ||
                        isWearableItem(item, inv) ||
                        isBodyPartItem(item, inv)
                    ) {
                        continue
                    }
                    val resolvedPt = resolveAttachmentPointId(targetId) ?: resolveAttachmentPointId(item.id)
                    considerFallbackItem(item.id, targetId, resolvedPt)
                }
            }

            val reconcilerCandidates = LinkedHashSet<UUID>()
            reconcilerCandidates.addAll(attachmentStateReconciler.snapshotAttachedItemIds())
            if (targetPointId != null) {
                reconcilerCandidates.addAll(attachmentStateReconciler.itemIdsAtPoint(targetPointId, scene, agentId))
            }
            for (attachedId in reconcilerCandidates) {
                val invItem = inv.findItem(attachedId)
                val targetId = invItem?.let { inv.linkTargetId(it) } ?: attachedId
                if (invItem?.assetType == AT_LINK_FOLDER) continue
                if (attachedId in wornWearableIds ||
                    targetId in wornWearableIds ||
                    (
                        invItem != null && (
                            (invItem.assetId != null && invItem.assetId in wornWearableIds) ||
                                isWearableItem(invItem, inv) ||
                                isBodyPartItem(invItem, inv)
                            )
                        )
                ) {
                    continue
                }
                val resolvedPt = resolveAttachmentPointId(targetId)
                    ?: if (attachedId != targetId) resolveAttachmentPointId(attachedId) else null
                considerFallbackItem(attachedId, targetId, resolvedPt)
            }

            if (sceneLocalIdsToDetach.isEmpty() && fallbackItemIdsToDetach.isEmpty()) return

            for (chunk in chunkObjectDetachIds(sceneLocalIdsToDetach)) {
                c.send(Messages.objectDetach(agentId, sessionId, chunk))
            }
            for (targetId in fallbackItemIdsToDetach) {
                c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
            }

            val nonCofDetachIds = LinkedHashSet<UUID>(tempSceneItemIds)
            nonCofDetachIds.addAll(optimisticSceneFullIds)
            reconcileRlvaForceDetachLocked(
                cofId = cofId,
                detachedTargetIds = detachedTargetIds,
                nonCofDetachIds = nonCofDetachIds,
                rlvaReleaseIds = rlvaReleaseIds,
            )
        }
    }

    private suspend fun dispatchRlvaForceRemoveOutfit(eff: RlvaEffect.ForceRemoveOutfit) {
        with(session) {
            withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                dispatchRlvaForceRemoveOutfitLocked(eff)
            }
        }
    }

    private suspend fun dispatchRlvaForceRemoveOutfitLocked(eff: RlvaEffect.ForceRemoveOutfit) {
        with(session) {
            ensureCurrentOutfitFolderLoaded()
            if (!isConnectedForOutfitAction()) return
            if (!awaitWearablesSyncedFromServer()) return
            if (!isConnectedForOutfitAction()) return

            var removedItemIds: Set<UUID> = emptySet()
            var cofId: UUID? = null
            var staleLinks: List<UUID> = emptyList()
            val _ = runGuardedWearableLayerOrderMutation(
                stackableOrderBySlot = emptyMap(),
                triggerSync = true,
                timeoutMs = rlvaCofSyncTimeoutMs,
                swallowCofErrors = true,
                mutateLocalState = {
                    removedItemIds = commitWearableMutation(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
                    ) { current, _ ->
                        val slotsToRemove = if (eff.layerName.isEmpty()) {
                            current.keys.filter { slot ->
                                !slot.isMandatoryBodyPart &&
                                    !slot.isBodyPart &&
                                    rlva.canRemoveOutfitLayer(slot.rlvaName) &&
                                    current[slot].orEmpty().isNotEmpty()
                            }
                        } else {
                            val targetSlot = WearableType.entries.firstOrNull { it.rlvaName == eff.layerName }
                            if (targetSlot == null ||
                                targetSlot.isMandatoryBodyPart ||
                                targetSlot.isBodyPart ||
                                !rlva.canRemoveOutfitLayer(targetSlot.rlvaName) ||
                                current[targetSlot].orEmpty().isEmpty()
                            ) {
                                emptyList()
                            } else {
                                listOf(targetSlot)
                            }
                        }
                        if (slotsToRemove.isEmpty()) {
                            return@commitWearableMutation WornWearablesStore.MutationDecision(
                                nextWearables = current,
                                result = emptySet(),
                                commit = false,
                                transmit = false,
                            )
                        }

                        val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
                        for ((slot, layers) in current) {
                            if (layers.isNotEmpty()) updatedWearables[slot] = layers.toMutableList()
                        }
                        val removed = LinkedHashSet<UUID>()
                        for (slot in slotsToRemove) {
                            val layers = updatedWearables.remove(slot).orEmpty()
                            for (wearable in layers) {
                                removed += wearable.itemId
                            }
                        }
                        val snapshot = updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
                        WornWearablesStore.MutationDecision(
                            nextWearables = snapshot,
                            result = removed,
                            commit = true,
                            transmit = true,
                        )
                    }
                    if (removedItemIds.isNotEmpty()) {
                        cofId = currentOutfitFolderId()
                        staleLinks = findStaleCofLinkIds(cofId, removedItemIds)
                    }
                },
                shouldRunCofSync = { cofId != null && staleLinks.isNotEmpty() },
                onSkippedCofSync = {
                    if (removedItemIds.isNotEmpty()) {
                        syncAppearanceToGrid()
                    }
                },
                cofMutation = { removeStaleCofLinks(cofId, staleLinks) },
            )
        }
    }

    private suspend fun dispatchRlvaForceDetachSelf(eff: RlvaEffect.ForceDetachSelf) {
        with(session) {
            withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                dispatchRlvaForceDetachSelfLocked(eff)
            }
        }
    }

    private suspend fun dispatchRlvaForceDetachSelfLocked(eff: RlvaEffect.ForceDetachSelf) {
        with(session) {
            val c = circuit ?: return
            ensureCurrentOutfitFolderLoaded()
            if (!isConnectedForOutfitAction()) return

            val issuingId = eff.objectId
            if (attachmentStateReconciler.isRecentlyDetached(issuingId)) return
            val inv = _inventory.value
            val cofId = currentOutfitFolderId()
            val selfLocalId = scene.findByFullId(agentId)?.localId
            val sceneObj = scene.findByFullId(issuingId) ?: scene.findByAttachItemId(issuingId, ownerLocalId = selfLocalId)
            val rootObj = sceneObj?.let { scene.attachmentRoot(it) } ?: sceneObj

            val detachedTargetIds = LinkedHashSet<UUID>()
            val nonCofDetachIds = LinkedHashSet<UUID>()
            val releaseIds = LinkedHashSet<UUID>()
            releaseIds += issuingId
            var detached = false

            if (selfLocalId != null && rootObj != null && rootObj.parentId == selfLocalId && rootObj.attachmentPoint > 0) {
                val isOptimisticallyDetached =
                    (rootObj.fullId != null && attachmentStateReconciler.isRecentlyDetached(rootObj.fullId)) ||
                        (rootObj.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(rootObj.attachItemId))
                if (isOptimisticallyDetached) return
                c.send(Messages.objectDetach(agentId, sessionId, listOf(rootObj.localId)))
                detached = true
                rootObj.fullId?.let { nonCofDetachIds += it }
                nonCofDetachIds += issuingId
                if (rootObj.isTemporaryOnRez) {
                    rootObj.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { nonCofDetachIds += it }
                } else {
                    rootObj.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { detachedTargetIds += it }
                    rootObj.fullId?.let { detachedTargetIds += it }
                }
                releaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(sceneObj, rootObj))
            } else {
                val invItem = inv.findItem(issuingId)
                val targetId = invItem?.let { inv.linkTargetId(it) } ?: issuingId
                if (attachmentStateReconciler.isRecentlyDetached(targetId)) return
                val cofItems = cofId?.let { inv.items[it].orEmpty() }.orEmpty()
                val isInCof = cofItems.any { it.id == issuingId || it.id == targetId || (it.assetType == AT_LINK && (it.assetId == issuingId || it.assetId == targetId)) }
                val attachedIds = attachmentStateReconciler.snapshotAttachedItemIds()
                val isTrackedAttached = issuingId in attachedIds || targetId in attachedIds
                if ((isInCof || isTrackedAttached) && targetId != Messages.NULL_UUID) {
                    c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
                    detached = true
                    detachedTargetIds += issuingId
                    detachedTargetIds += targetId
                    releaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(issuingId, targetId, includeNameFallback = true))
                }
            }

            if (!detached) return

            reconcileRlvaForceDetachLocked(
                cofId = cofId,
                detachedTargetIds = detachedTargetIds,
                nonCofDetachIds = nonCofDetachIds,
                rlvaReleaseIds = releaseIds,
            )
        }
    }

    private fun findStaleCofLinkIds(
        cofId: UUID?,
        targetIds: Set<UUID>,
    ): List<UUID> {
        with(session) {
            if (cofId == null || targetIds.isEmpty()) return emptyList()
            return _inventory.value.items[cofId].orEmpty()
                .filter { cofEntry ->
                    cofEntry.id in targetIds ||
                        (cofEntry.assetType == AT_LINK && cofEntry.assetId in targetIds)
                }
                .map { it.id }
        }
    }

    private suspend fun removeStaleCofLinks(
        cofId: UUID?,
        staleLinkIds: List<UUID>,
    ): Boolean {
        with(session) {
            val targetCofId = cofId ?: return false
            return cofCoordinator.removeLinksByIds(targetCofId, staleLinkIds)
        }
    }

    private suspend fun reconcileRlvaForceDetachLocked(
        cofId: UUID?,
        detachedTargetIds: Set<UUID>,
        nonCofDetachIds: Set<UUID>,
        rlvaReleaseIds: Set<UUID>,
    ) {
        with(session) {
            val expandedDetachedIds = if (detachedTargetIds.isNotEmpty()) {
                expandAttachmentItemIds(detachedTargetIds)
            } else {
                emptySet()
            }
            if (expandedDetachedIds.isNotEmpty()) {
                attachmentStateReconciler.recordDetach(expandedDetachedIds, recordOptimisticCofRemoval = cofId != null)
            }
            val remainingNonCofDetachIds = LinkedHashSet<UUID>(nonCofDetachIds)
            remainingNonCofDetachIds.removeAll(expandedDetachedIds)
            if (remainingNonCofDetachIds.isNotEmpty()) {
                attachmentStateReconciler.recordDetach(remainingNonCofDetachIds, recordOptimisticCofRemoval = false)
            }
            for (id in rlvaReleaseIds) {
                rlva.releaseObject(id)
            }
            if (rlva.enabled) {
                _rlvaRestrictions.value = rlva.activeRestrictions()
                _rlvaVisionSphere.value = rlva.visionSphereState()
            }

            val staleLinks = findStaleCofLinkIds(cofId, expandedDetachedIds)
            val _ = runGuardedWearableLayerOrderMutation(
                stackableOrderBySlot = emptyMap(),
                triggerSync = true,
                timeoutMs = rlvaCofSyncTimeoutMs,
                swallowCofErrors = true,
                mutateLocalState = {},
                shouldRunCofSync = { cofId != null && staleLinks.isNotEmpty() },
                onSkippedCofSync = {
                    syncAppearanceToGrid()
                },
                cofMutation = { removeStaleCofLinks(cofId, staleLinks) },
            )
        }
    }

    private suspend fun dispatchRlvaQueryAttachments(
        c: Circuit,
        eff: RlvaEffect.QueryAttachments,
    ) {
        with(session) {
            val reply = withOutfitMutationLock {
                val wornPoints = wornAttachmentPointsSnapshot()
                RlvaEngine.formatGetAttachReply(wornPoints, eff.pointName)
            }
            c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
        }
    }

    private suspend fun dispatchRlvaQueryOutfit(
        c: Circuit,
        eff: RlvaEffect.QueryOutfit,
    ) {
        with(session) {
            val reply = withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock null
                val _ = awaitWearablesSyncedFromServer()
                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock null
                val wornTypes = wornWearables.value.filterValues { it.isNotEmpty() }.keys
                RlvaEngine.formatGetOutfitReply(wornTypes, eff.layerName)
            } ?: return
            c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
        }
    }

    private fun wornAttachmentPointsSnapshot(): Set<Int> {
        with(session) {
            val points = HashSet<Int>()
            val selfId = agentIdBacking ?: return points
            val selfLocalId = scene.findByFullId(selfId)?.localId
            val detachedSceneAttachItemIds = HashSet<UUID>()
            if (selfLocalId != null) {
                for (obj in scene.wornHudCandidates(selfLocalId)) {
                    if (obj.parentId == selfLocalId && obj.attachmentPoint in 1..RlvaEngine.MAX_ATTACHMENT_POINT_ID) {
                        val isOptimisticallyDetached =
                            (obj.fullId != null && attachmentStateReconciler.isRecentlyDetached(obj.fullId)) ||
                                (obj.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(obj.attachItemId))
                        if (isOptimisticallyDetached) {
                            obj.attachItemId?.let { detachedSceneAttachItemIds += it }
                        } else {
                            points += obj.attachmentPoint
                        }
                    }
                }
                for (obj in scene.bodyAttachmentsOf(selfLocalId)) {
                    if (obj.parentId == selfLocalId && obj.attachmentPoint in 1..RlvaEngine.MAX_ATTACHMENT_POINT_ID) {
                        val isOptimisticallyDetached =
                            (obj.fullId != null && attachmentStateReconciler.isRecentlyDetached(obj.fullId)) ||
                                (obj.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(obj.attachItemId))
                        if (isOptimisticallyDetached) {
                            obj.attachItemId?.let { detachedSceneAttachItemIds += it }
                        } else {
                            points += obj.attachmentPoint
                        }
                    }
                }
            }
            for (itemId in attachmentStateReconciler.snapshotAttachedItemIds()) {
                if (itemId in detachedSceneAttachItemIds || attachmentStateReconciler.isRecentlyDetached(itemId)) continue
                val pt = attachmentStateReconciler.resolvePointId(itemId, scene, selfId)
                if (pt != null && pt in 1..RlvaEngine.MAX_ATTACHMENT_POINT_ID) {
                    points += pt
                }
            }
            return points
        }
    }

    fun cancelPendingSit(stopWalkToSitAutoPilot: Boolean = false) {
        with(session) {
            synchronized(sitStateLock) {
                val current = pendingSitRequest ?: return
                pendingSitRequest = null
                if (stopWalkToSitAutoPilot && current.awaitingAutoPilotArrival) {
                    stopAutoPilot()
                }
            }
        }
    }

    fun requestSitInternal(
        targetId: UUID,
        offset: Vec3,
        rlvaForced: Boolean = false,
        reRequestCount: Int = 0,
    ) {
        with(session) {
            val c = circuit ?: return
            synchronized(sitStateLock) {
                stopAutoPilot()
                pendingSitRequest = null
                pendingGroundSitAfterStand = false
                pendingGroundSitAfterStandRlvaForced = false
                setStandUpLatchUntilMs(0L)
                val now = monotonicClock()
                pendingSitRequest = PendingSitRequest(
                    targetId = targetId,
                    offset = offset,
                    requestedAtMs = now,
                    deadlineMs = now + SIT_REQUEST_TIMEOUT_MS,
                    rlvaForced = rlvaForced,
                    reRequestCount = reRequestCount,
                )
            }
            c.send(Messages.agentRequestSit(agentId, sessionId, targetId, offset.x, offset.y, offset.z))
        }
    }

    private fun failPendingSitRequest() {
        with(session) {
            synchronized(sitStateLock) {
                pendingSitRequest = null
                val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
                val stillSeatedOnObject = parented || (_isSeated.value && !_isGroundSitting.value)
                if (!stillSeatedOnObject) {
                    if (pendingSitTarget == PendingSitTarget.OBJECT) {
                        pendingSitTarget = null
                        pendingSitUntilMs = 0L
                        pendingObjectSit = null
                    }
                    _sitCamera.value = null
                }
            }
            _notices.tryEmit(ViewerNotice.Error("Unable to sit on target object", typedReason = SessionNoticeReason.UnableToSitOnObject))
        }
    }

    fun onAvatarSitResponse(m: Incoming.AvatarSitResponse) {
        with(session) {
            if (m.targetId == Messages.NULL_UUID) {
                failPendingSitRequest()
                return
            }
            if (m.autoPilot) {
                val targetPos = resolveSitTargetWorldPosition(m.targetId, m.sitPosition)
                if (targetPos == null) {
                    failPendingSitRequest()
                    return
                }
                var emitUnsitNotice = false
                var failReRequestCap = false
                synchronized(sitStateLock) {
                    val now = monotonicClock()
                    val priorRequest = pendingSitRequest
                    val priorOffset = priorRequest?.offset ?: Vec3.ZERO
                    val isRlvaForced = priorRequest?.rlvaForced == true
                    val priorReRequestCount = priorRequest?.reRequestCount ?: 0
                    val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
                    val needsStandUp = _isSeated.value || parented
                    if (needsStandUp) {
                        if (!isRlvaForced && !rlva.canUnsit()) {
                            pendingSitRequest = null
                            emitUnsitNotice = true
                            return@synchronized
                        }
                        if (priorReRequestCount >= MAX_SIT_AUTOPILOT_RE_REQUESTS) {
                            pendingSitRequest = null
                            failReRequestCap = true
                            return@synchronized
                        }
                        val triggeredStandTeleport = standUpInternal()
                        if (triggeredStandTeleport) {
                            return@synchronized
                        }
                    }
                    pendingSitRequest = PendingSitRequest(
                        targetId = m.targetId,
                        offset = priorOffset,
                        requestedAtMs = now,
                        deadlineMs = now + SIT_AUTOPILOT_TIMEOUT_MS,
                        response = m,
                        awaitingAutoPilotArrival = true,
                        rlvaForced = isRlvaForced,
                        requiresFreshSitRequest = needsStandUp,
                        reRequestCount = priorReRequestCount,
                    )
                    val targetLabel = _objectProperties.value[m.targetId]?.name?.takeIf { it.isNotBlank() }
                        ?: names[m.targetId]?.takeIf { it.isNotBlank() }
                        ?: "Sit target"
                    val started = startAutoPilotTo(
                        x = targetPos.x,
                        y = targetPos.y,
                        z = targetPos.z,
                        label = targetLabel,
                        stopDistanceMeters = 1.5f,
                        announce = false,
                    )
                    if (!started) {
                        pendingSitRequest = null
                    }
                }
                if (emitUnsitNotice) {
                    _notices.tryEmit(ViewerNotice.Error("Standing up is restricted by RLVa", typedReason = SessionNoticeReason.RlvaStandingUpRestricted))
                } else if (failReRequestCap) {
                    failPendingSitRequest()
                }
                return
            }
            confirmSit(m)
        }
    }

    fun recordPreSitOriginLocked(self: SimObject?) {
        with(session) {
            val unparentedPos = if (self != null && self.parentId == 0L) {
                scene.worldTransform(self)?.first
            } else {
                null
            }
            val pos: Vec3?
            val regionHandle: Long
            if (unparentedPos != null) {
                pos = unparentedPos
                regionHandle = currentRootRegionHandle()
            } else if (lastUnparentedPosition != null) {
                pos = lastUnparentedPosition
                regionHandle = lastUnparentedRegionHandle.takeIf { it != 0L } ?: currentRootRegionHandle()
            } else {
                pos = self?.let { scene.worldTransform(it)?.first } ?: _agentPosition.value
                regionHandle = currentRootRegionHandle()
            }
            if (pos != null && regionHandle != 0L) {
                rlva.recordStandOrigin(regionHandle, pos.x, pos.y, pos.z)
            }
        }
    }

    fun confirmSit(response: Incoming.AvatarSitResponse) {
        with(session) {
            val c = circuit ?: return
            synchronized(sitStateLock) {
                val self = scene.findByFullId(agentId)
                recordPreSitOriginLocked(self)
                pendingSitRequest = null
                pendingGroundSitAfterStand = false
                pendingGroundSitAfterStandRlvaForced = false
                stopAutoPilot()
                setStandUpLatchUntilMs(0L)
                sitOnGroundLatchUntilMs = 0L
                val priorParentLocalId = self?.parentId ?: 0L
                val priorParentRootLocalId = resolveParentLinksetRootLocalIdLocked(priorParentLocalId)
                val expectedLinksetRootLocalId = resolveLinksetRootLocalIdLocked(response.targetId)
                val candidateSitCamera = if (response.cameraEyeOffset != Vec3.ZERO || response.cameraAtOffset != Vec3.ZERO || response.forceMouselook) {
                    SitCameraConfig(
                        targetId = response.targetId,
                        sitPosition = response.sitPosition,
                        sitRotation = response.sitRotation,
                        cameraEyeOffset = response.cameraEyeOffset,
                        cameraAtOffset = response.cameraAtOffset,
                        forceMouselook = response.forceMouselook,
                    )
                } else {
                    null
                }
                val previousSitCamera = _sitCamera.value
                val sameLinksetSwitch = priorParentLocalId != 0L &&
                    expectedLinksetRootLocalId != null &&
                    expectedLinksetRootLocalId == priorParentRootLocalId
                val shouldStage = priorParentLocalId != 0L && !sameLinksetSwitch
                pendingObjectSit = PendingObjectSitTransition(
                    targetId = response.targetId,
                    expectedLinksetRootLocalId = expectedLinksetRootLocalId,
                    priorParentLocalId = priorParentLocalId,
                    candidateSitCamera = candidateSitCamera,
                    previousSitCamera = previousSitCamera,
                    staged = shouldStage,
                )
                pendingSitTarget = PendingSitTarget.OBJECT
                pendingSitUntilMs = monotonicClock() + sitTransitionGraceMs
                _isGroundSitting.value = false
                clearFlightState(clearPending = true)
                clearMovementAndSprintState()
                clearReconciledPosture()
                if (_locomotion.value.isGroundSitting) {
                    _locomotion.update { it.copy(isGroundSitting = false) }
                }
                if (!shouldStage) {
                    _sitCamera.value = candidateSitCamera
                }
            }
            c.send(Messages.agentSit(agentId, sessionId))
            syncSimulatorAlwaysRun()
            sendAgentUpdate()
        }
    }

    private fun monotonicLatchDeadline(durationMs: Long): Long {
        with(session) {
            val deadline = monotonicClock() + durationMs
            return if (deadline == 0L) 1L else deadline
        }
    }

    private fun standUpInternal(
        queueGroundSitAfterStand: Boolean = false,
        queueGroundSitAfterStandRlvaForced: Boolean = false,
    ): Boolean {
        with(session) {
            lovense.onSafetyStop("Stand up")
            val standTpEffect = synchronized(sitStateLock) {
                val wasSeatedOnObject = wasObjectSeated ||
                    (_isSeated.value && !_isGroundSitting.value) ||
                    pendingSitTarget == PendingSitTarget.OBJECT ||
                    (scene.findByFullId(agentId)?.parentId?.let { it != 0L } == true)
                wasObjectSeated = false
                cancelPendingSit(stopWalkToSitAutoPilot = true)
                _sitCamera.value = null
                val now = monotonicClock()
                pendingSitTarget = PendingSitTarget.STAND
                pendingSitUntilMs = now + sitTransitionGraceMs
                pendingObjectSit = null
                sitOnGroundLatchUntilMs = 0L
                setStandUpLatchUntilMs(monotonicLatchDeadline(STAND_UP_LATCH_MS))
                _isSeated.value = false
                _isGroundSitting.value = false
                val nextSwimming = computeIsSwimming(
                    agentZ = _agentPosition.value?.z,
                    waterHeight = _region.value?.waterHeight,
                    seated = false,
                    groundSitting = false,
                )
                _locomotion.update { cur ->
                    if (!cur.isSeated && !cur.isGroundSitting && cur.isSwimming == nextSwimming) {
                        cur
                    } else {
                        cur.copy(isSeated = false, isGroundSitting = false, isSwimming = nextSwimming)
                    }
                }
                val effect = if (wasSeatedOnObject) rlva.consumeStandTeleportEffect() else null
                val shouldQueueGroundSit = queueGroundSitAfterStand && effect == null
                pendingGroundSitAfterStand = shouldQueueGroundSit
                pendingGroundSitAfterStandRlvaForced = shouldQueueGroundSit && queueGroundSitAfterStandRlvaForced
                effect
            }
            sendAgentUpdate()
            agentUpdateWake.trySend(Unit)
            if (standTpEffect != null) {
                dispatchRlvaEffects(listOf(standTpEffect))
                return true
            }
            return false
        }
    }

    fun resolveSelfAvatarAndPosition(): Pair<SimObject?, Vec3?> {
        with(session) {
            val selfAvatar = agentIdBacking?.let { scene.findByFullId(it) }
            val ownPos = selfAvatar?.let { scene.worldTransform(it)?.first }
                ?: _agentPosition.value
            return selfAvatar to ownPos
        }
    }

    /**
     * Side-effect-free RLVa sit eligibility and reachability query (`@sit=n`, `@sittp`,
     * and `@unsit=n` while seated).
     *
     * Reuses the exact restriction precedence (`@sit=n`, then `@sittp`, then seated/parented `@unsit=n`),
     * avatar position resolution, target position resolution, and [RLVA_REACH_TOLERANCE_METERS]
     * tolerance enforced by [sitOn] without emitting error notices.
     */
    fun queryRlvaSitReach(
        targetId: UUID?,
        rlvaEnabled: Boolean = session.rlva.enabled,
    ): RlvaSitReach {
        with(session) {
            if (!rlvaEnabled || !rlva.enabled) return RlvaSitReach(allowed = true)
            if (!rlva.canSit()) {
                return RlvaSitReach(
                    allowed = false,
                    blockedBySitRestriction = true,
                )
            }
            val (selfAvatar, ownPos) = resolveSelfAvatarAndPosition()
            val maxSit = rlva.maxSitDistanceMeters()
            var avatarDist: Float? = null
            if (maxSit != null) {
                val sceneObj = targetId?.let { scene.findByFullId(it) }
                val targetPos = sceneObj?.let { scene.worldTransform(it)?.first }
                if (targetPos != null && ownPos != null) {
                    val dx = targetPos.x - ownPos.x
                    val dy = targetPos.y - ownPos.y
                    val dz = targetPos.z - ownPos.z
                    val dist = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
                    avatarDist = dist
                    if (dist > maxSit + RLVA_REACH_TOLERANCE_METERS) {
                        return RlvaSitReach(
                            allowed = false,
                            blockedByDistance = true,
                            maxDistanceMeters = maxSit,
                            avatarDistanceMeters = dist,
                        )
                    }
                }
            }
            val parented = selfAvatar?.let { it.parentId != 0L } == true
            if ((_isSeated.value || parented) && !rlva.canUnsit()) {
                return RlvaSitReach(
                    allowed = false,
                    blockedByUnsitRestriction = true,
                    maxDistanceMeters = maxSit,
                    avatarDistanceMeters = avatarDist,
                )
            }
            return RlvaSitReach(
                allowed = true,
                maxDistanceMeters = maxSit,
                avatarDistanceMeters = avatarDist,
            )
        }
    }

    /** Request to sit on an in-world object. Respects RLVa `@sit=n`, `@sittp`, and `@unsit=n` while seated. */
    fun sitOn(targetId: UUID, offset: Vec3 = Vec3.ZERO): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            if (circuit == null) return false
            val targetObj = scene.findByFullId(targetId)
            if (targetObj != null && !scene.canSitOn(targetObj)) return false
            val sitReach = queryRlvaSitReach(targetId)
            if (sitReach.blockedBySitRestriction) {
                _notices.tryEmit(ViewerNotice.Error("Sitting is restricted by RLVa", typedReason = SessionNoticeReason.RlvaSittingRestricted))
                return false
            }
            if (sitReach.blockedByDistance) {
                val maxSit = sitReach.maxDistanceMeters ?: 0f
                _notices.tryEmit(ViewerNotice.Error("Object is too far to sit (RLVa limit: %.1f m)".format(maxSit), typedReason = SessionNoticeReason.RlvaSitDistanceExceeded(maxSit)))
                return false
            }
            if (sitReach.blockedByUnsitRestriction) {
                _notices.tryEmit(ViewerNotice.Error("Standing up is restricted by RLVa", typedReason = SessionNoticeReason.RlvaStandingUpRestricted))
                return false
            }
            requestSitInternal(targetId, offset)
            return true
        }
    }

    fun beginGroundSitLatch(queuedForArrival: Boolean = false) {
        with(session) {
            synchronized(sitStateLock) {
                pendingGroundSitAfterStand = false
                pendingGroundSitAfterStandRlvaForced = false
                // Only a ground sit asked for while a teleport/handoff is already in flight
                // is a request to sit at the destination. The queued re-sit latch itself is
                // not a new request, so it must not re-arm this for a later arrival reset.
                groundSitRequestedDuringTeleport =
                    !queuedForArrival && teleportOrHandoffInFlight()
                cancelPendingSit(stopWalkToSitAutoPilot = true)
                _sitCamera.value = null
                val now = monotonicClock()
                pendingSitTarget = PendingSitTarget.GROUND
                pendingSitUntilMs = now + sitTransitionGraceMs
                pendingObjectSit = null
                setStandUpLatchUntilMs(0L)
                sitOnGroundLatchUntilMs = monotonicLatchDeadline(SIT_ON_GROUND_LATCH_MS)
                _isSeated.value = true
                _isGroundSitting.value = true
                clearFlightState(clearPending = true)
                clearMovementAndSprintState()
                _locomotion.update {
                    it.copy(
                        isSeated = true,
                        isGroundSitting = true,
                        isFlying = false,
                        isFlyingSlow = false,
                        isFalling = false,
                        isPreJumping = false,
                        isJumping = false,
                        isLanding = false,
                        isSoftLanding = false,
                        isCrouching = false,
                        isCrouchWalking = false,
                        isSwimming = false,
                    )
                }
            }
            syncSimulatorAlwaysRun()
            sendAgentUpdate()
            agentUpdateWake.trySend(Unit)
        }
    }

    fun isAirborneForGroundSit(): Boolean = with(session) {
        synchronized(autoPilotLock) {
            val loco = _locomotion.value
            _isFlying.value ||
                pendingFlyState == true ||
                loco.isFlying ||
                loco.isFlyingSlow ||
                loco.isFalling ||
                loco.isJumping
        }
    }

    fun sitOnGroundInternal(rlvaForced: Boolean): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            if (!rlvaForced && !rlva.canSit()) {
                _notices.tryEmit(ViewerNotice.Error("Sitting is restricted by RLVa", typedReason = SessionNoticeReason.RlvaSittingRestricted))
                return false
            }
            if (!rlvaForced && !rlva.canSitGround()) {
                _notices.tryEmit(ViewerNotice.Error("Ground sitting is restricted by RLVa", typedReason = SessionNoticeReason.RlvaGroundSittingRestricted))
                return false
            }
            var blockedByUnsit = false
            var stoodUpForGroundSit = false
            var airborne = false
            synchronized(sitStateLock) {
                val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
                if (!rlvaForced && (_isSeated.value || parented || pendingGroundSitAfterStand) && !rlva.canUnsit()) {
                    blockedByUnsit = true
                    return@synchronized
                }
                if ((_isSeated.value && !_isGroundSitting.value) || parented || pendingGroundSitAfterStand) {
                    val _ = standUpInternal(
                        queueGroundSitAfterStand = true,
                        queueGroundSitAfterStandRlvaForced = rlvaForced,
                    )
                    stoodUpForGroundSit = true
                    return@synchronized
                }
                if (isAirborneForGroundSit()) {
                    airborne = true
                    return@synchronized
                }
                beginGroundSitLatch()
            }
            if (blockedByUnsit) {
                _notices.tryEmit(ViewerNotice.Error("Standing up is restricted by RLVa", typedReason = SessionNoticeReason.RlvaStandingUpRestricted))
                return false
            }
            if (stoodUpForGroundSit) return true
            if (airborne) return false
            return true
        }
    }

    /** Stand up from any sat-on object or ground sit. Respects RLVa `@unsit=n`. */
    fun standUp(): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            if (!rlva.canUnsit()) {
                _notices.tryEmit(ViewerNotice.Error("Standing up is restricted by RLVa", typedReason = SessionNoticeReason.RlvaStandingUpRestricted))
                return false
            }
            val _ = standUpInternal()
            return true
        }
    }

    fun onMoneyBalance(m: Incoming.MoneyBalance) {
        with(session) {
            val nilId = UUID(0, 0)
            if (m.success) {
                _balance.value = m.balance
                _balanceReplySequence.update { it + 1L }
                landHoldingsController.onMoneyBalanceTier(
                    squareMetersCredit = m.squareMetersCredit,
                    squareMetersCommitted = m.squareMetersCommitted,
                )
            }
            val desc = m.description.trim()
            val hasTxNotice = desc.isNotEmpty() || m.amount > 0 || !m.success
            if (!hasTxNotice) {
                // Plain MoneyBalanceRequest reply: fill in balanceAfter on any just-sent outgoing payment that lacked it.
                if (m.success) {
                    _paymentNotices.update { list ->
                        val idx = list.indexOfFirst { it.direction == PaymentDirection.OUTGOING && it.status == PaymentStatus.SENT && it.balanceAfter == null }
                        if (idx < 0) {
                            list
                        } else {
                            list.toMutableList().apply {
                                this[idx] = this[idx].copy(status = PaymentStatus.CONFIRMED, balanceAfter = m.balance)
                            }
                        }
                    }
                }
                return
            }

            if (!m.success) {
                val failMsg = desc.ifBlank { "L$ payment failed" }
                _notices.tryEmit(ViewerNotice.Error(failMsg, typedReason = SessionNoticeReason.PaymentFailed(desc.takeIf { it.isNotBlank() })))
                system(failMsg)
                _paymentNotices.update { list ->
                    val pendingIdx = list.indexOfFirst {
                        it.direction == PaymentDirection.OUTGOING &&
                            it.status == PaymentStatus.SENT &&
                            (m.destId == nilId || it.targetId == m.destId) &&
                            (m.amount <= 0 || it.amount == m.amount)
                    }
                    if (pendingIdx >= 0) {
                        list.toMutableList().apply {
                            this[pendingIdx] = this[pendingIdx].copy(
                                status = PaymentStatus.FAILED,
                                simulatorMessage = failMsg,
                                balanceAfter = _balance.value,
                            )
                        }
                    } else {
                        (
                            listOf(
                                PaymentNotice(
                                    id = nextId(),
                                    direction = PaymentDirection.SYSTEM,
                                    status = PaymentStatus.FAILED,
                                    targetId = m.destId.takeIf { it != nilId },
                                    targetName = m.destId.takeIf { it != nilId }?.let { names[it] } ?: "—",
                                    isResident = true,
                                    amount = m.amount.coerceAtLeast(0),
                                    simulatorMessage = failMsg,
                                    balanceAfter = _balance.value,
                                    timestampMs = clock(),
                                ),
                            ) + list
                            ).take(MAX_PAYMENT_NOTICES)
                    }
                }
                return
            }

            // Successful transaction notice from simulator (outgoing confirmation or incoming receipt).
            val isOutgoing = m.sourceId == selfId || (m.sourceId == nilId && _paymentNotices.value.any { it.direction == PaymentDirection.OUTGOING && it.status == PaymentStatus.SENT })
            if (isOutgoing) {
                _paymentNotices.update { list ->
                    val pendingIdx = list.indexOfFirst {
                        it.direction == PaymentDirection.OUTGOING &&
                            (it.status == PaymentStatus.SENT || it.simulatorMessage.isEmpty()) &&
                            (m.destId == nilId || it.targetId == m.destId) &&
                            (m.amount <= 0 || it.amount == m.amount)
                    }
                    if (pendingIdx >= 0) {
                        list.toMutableList().apply {
                            this[pendingIdx] = this[pendingIdx].copy(
                                status = PaymentStatus.CONFIRMED,
                                simulatorMessage = desc,
                                balanceAfter = m.balance,
                            )
                        }
                    } else if (desc.isNotEmpty()) {
                        (
                            listOf(
                                PaymentNotice(
                                    id = nextId(),
                                    direction = PaymentDirection.OUTGOING,
                                    status = PaymentStatus.CONFIRMED,
                                    targetId = m.destId.takeIf { it != nilId },
                                    targetName = m.destId.takeIf { it != nilId }?.let { names[it] } ?: "—",
                                    isResident = m.transactionType == PaymentValidator.TRANS_GIFT,
                                    amount = m.amount.coerceAtLeast(0),
                                    description = m.itemDescription,
                                    simulatorMessage = desc,
                                    balanceAfter = m.balance,
                                    timestampMs = clock(),
                                ),
                            ) + list
                            ).take(MAX_PAYMENT_NOTICES)
                    } else {
                        list
                    }
                }
                if (desc.isNotEmpty()) system(desc)
            } else {
                val fromId = m.sourceId.takeIf { it != nilId }
                if (fromId != null) requestNames(listOf(fromId))
                val senderName = fromId?.let { names[it] } ?: "—"
                _paymentNotices.update { list ->
                    (
                        listOf(
                            PaymentNotice(
                                id = nextId(),
                                direction = if (m.amount > 0) PaymentDirection.INCOMING else PaymentDirection.SYSTEM,
                                status = PaymentStatus.RECEIVED,
                                targetId = fromId,
                                targetName = senderName,
                                isResident = true,
                                amount = m.amount.coerceAtLeast(0),
                                description = m.itemDescription,
                                simulatorMessage = desc,
                                balanceAfter = m.balance,
                                timestampMs = clock(),
                            ),
                        ) + list
                        ).take(MAX_PAYMENT_NOTICES)
                }
                if (desc.isNotEmpty()) system(desc)
            }
        }
    }

    /**
     * Query an object's `PayPriceReply` (Low 162) via `RequestPayPrice` (Low 161), and also
     * request its `ObjectPropertiesFamily` (Medium 5 -> Medium 10) + owner `UUIDNameRequest` so
     * both object name and owner name are known before user confirmation (`llfloaterpay.cpp`).
     */
    suspend fun requestObjectPayPrice(
        objectId: UUID,
        knownOwnerId: UUID? = null,
        timeoutMs: Long = 4_000,
    ): ObjectPayPrice? {
        with(session) {
            requireConnected()
            val nilId = UUID(0, 0)
            val existingOwner = knownOwnerId?.takeIf { it != nilId }
                ?: scene.findByFullId(objectId)?.ownerId?.takeIf { it != nilId }
                ?: objectOwnersBacking[objectId]?.takeIf { it != nilId }
            if (existingOwner != null) {
                objectOwnersBacking[objectId] = existingOwner
                objectOwnersDirty.set(false)
                _objectOwners.value = objectOwnersBacking.toMap()
                requestNames(listOf(existingOwner))
            }
            val wait = CompletableDeferred<ObjectPayPrice>()
            payPriceWaits.put(objectId, wait)?.cancel()
            val c = circuit ?: run {
                payPriceWaits.remove(objectId, wait)
                return null
            }
            c.send(Messages.requestObjectPropertiesFamily(agentId, sessionId, objectId))
            c.send(Messages.requestPayPrice(objectId))
            return try {
                withTimeoutOrNull(timeoutMs) { wait.await() }
            } finally {
                payPriceWaits.remove(objectId, wait)
            }
        }
    }

    /** Request simulator display names (`UUIDNameRequest`) for any unknown UUIDs. */
    fun ensureNamesRequested(ids: List<UUID>) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            val nilId = UUID(0, 0)
            requestNames(ids.filter { it != nilId })
        }
    }

    /** Resolve the best known owner/group name for an object, or null when not yet reported (`FAKE_DATA_POLICY`). */
    fun knownObjectOwnerName(objectId: UUID, fallbackOwnerId: UUID? = null): String? {
        with(session) {
            val nilId = UUID(0, 0)
            val ownerId = _objectOwners.value[objectId]
                ?: fallbackOwnerId?.takeIf { it != nilId }
                ?: scene.findByFullId(objectId)?.ownerId?.takeIf { it != nilId }
                ?: return null
            if (objectId in _groupOwnedObjects.value) {
                return resolveGroupNameOrNull(ownerId)?.let { "$it (Group)" } ?: "Group-owned"
            }
            return names[ownerId]
        }
    }

    /**
     * Validate and transmit a confirmed L$ transfer (`MoneyTransferRequest`, Low 311), immediately
     * refresh the session L$ balance (`MoneyBalanceRequest`, Low 313), and record the transfer in
     * [paymentNotices] and system chat. Rejects invalid or over-balance amounts locally without
     * transmitting any packet.
     */
    fun submitConfirmedPayment(
        targetId: UUID,
        targetName: String,
        amount: Int,
        isResident: Boolean,
        ownerName: String? = null,
        description: String = "",
        usingCustomInput: Boolean = false,
    ): PaymentSubmissionResult {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                return PaymentSubmissionResult.Disconnected
            }
            val payPrice = if (isResident) null else _payPrices.value[targetId]
            val validation = PaymentValidator.validate(
                amount = amount,
                rawInputEmpty = false,
                currentBalance = _balance.value,
                isResident = isResident,
                targetId = targetId,
                selfId = selfId,
                payPrice = payPrice,
                usingCustomInput = usingCustomInput,
            )
            if (validation !is PaymentValidationResult.Valid) {
                return PaymentSubmissionResult.Rejected(validation)
            }
            val txType = if (isResident) PaymentValidator.TRANS_GIFT else PaymentValidator.TRANS_PAY_OBJECT
            val resolvedName = names[targetId]?.takeIf { it.isNotBlank() } ?: targetName.ifBlank { "—" }
            val resolvedObjectName = names[targetId]?.takeIf { it.isNotBlank() }
                ?: targetName.takeIf { it.isNotBlank() && it != "—" }
                ?: objectPropertiesBacking[targetId]?.name?.takeIf { it.isNotBlank() }
            val cleanDescription = if (isResident) {
                PaymentValidator.sanitizeDescription(description)
            } else {
                PaymentValidator.sanitizeDescription(
                    description.takeIf { it.isNotBlank() } ?: resolvedObjectName.orEmpty(),
                )
            }
            val isGroupOwned = !isResident && (
                targetId in _groupOwnedObjects.value ||
                    ObjectPermissionsLogic.isGroupOwned(objectPropertiesBacking[targetId])
                )
            val flags = if (isGroupOwned) Messages.TRANSACTION_FLAG_DEST_GROUP else 0
            val resolvedOwner = if (isResident) null else (knownObjectOwnerName(targetId) ?: ownerName?.takeIf { it.isNotBlank() })
            val notice = PaymentNotice(
                id = nextId(),
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.SENT,
                targetId = targetId,
                targetName = resolvedName,
                isResident = isResident,
                ownerName = resolvedOwner,
                amount = validation.amount,
                description = cleanDescription,
                timestampMs = clock(),
            )
            _paymentNotices.update { (listOf(notice) + it).take(MAX_PAYMENT_NOTICES) }
            circuit!!.send(
                Messages.moneyTransferRequest(
                    agentId = agentId,
                    sessionId = sessionId,
                    destId = targetId,
                    amount = validation.amount,
                    transactionType = txType,
                    description = cleanDescription,
                    flags = flags,
                ),
            )
            circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
            val noteSuffix = if (cleanDescription.isNotBlank()) " ($cleanDescription)" else ""
            system("Paid L$ ${validation.amount} to $resolvedName$noteSuffix")
            return PaymentSubmissionResult.Sent(notice)
        }
    }

    /** Pay L$ to an object or resident (MoneyTransferRequest Low 311), enforcing local balance & positive-amount guardrails. */
    fun payObject(targetId: UUID, amount: Int, isResident: Boolean = false, description: String = "") {
        with(session) {
            requireConnected()
            val result = submitConfirmedPayment(
                targetId = targetId,
                targetName = names[targetId] ?: "—",
                amount = amount,
                isResident = isResident,
                description = description,
            )
            if (result is PaymentSubmissionResult.Rejected) {
                throw IllegalArgumentException("Payment rejected locally: ${result.reason}")
            }
        }
    }

    /**
     * Resolve a world object target [localId] to its non-avatar linkset root before sending
     * `ObjectDelete`, `DeRezObject`, or `ObjectAttach`.
     *
     * Rejects avatars and worn attachments (including child prims of worn attachments) with a
     * [ViewerNotice.Error] and returns `null`. When [localId] is absent from [scene], falls back
     * to the caller-supplied [localId] to preserve headless/test behavior.
     */
    fun resolveWorldObjectTarget(localId: Long, actionLabel: String): ResolvedWorldObjectTarget? {
        with(session) {
            val obj = scene.get(localId) ?: return ResolvedWorldObjectTarget(localId = localId, obj = null)
            val action = when (actionLabel) {
                "delete" -> WorldObjectAction.DELETE
                "take" -> WorldObjectAction.TAKE
                "take a copy of" -> WorldObjectAction.TAKE_COPY
                "return" -> WorldObjectAction.RETURN
                "trash" -> WorldObjectAction.TRASH
                else -> WorldObjectAction.ATTACH
            }
            if (obj.isAvatar) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Cannot $actionLabel an avatar",
                        typedReason = SessionNoticeReason.CannotTargetAvatar(action),
                    ),
                )
                return null
            }
            if (scene.attachmentRoot(obj) != null) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Cannot $actionLabel a worn attachment; detach it first",
                        typedReason = SessionNoticeReason.CannotTargetWornAttachment(action),
                    ),
                )
                return null
            }
            val root = scene.root(obj)
            if (root?.isAvatar == true) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Cannot $actionLabel an avatar",
                        typedReason = SessionNoticeReason.CannotTargetAvatar(action),
                    ),
                )
                return null
            }
            val targetObj = root ?: obj
            return ResolvedWorldObjectTarget(localId = targetObj.localId, obj = targetObj)
        }
    }

    /** Delete an in-world object (ObjectDelete Low 89). */
    fun deleteObject(localId: Long) {
        with(session) {
            requireConnected()
            val target = resolveWorldObjectTarget(localId, "delete") ?: return
            circuit!!.send(Messages.objectDelete(agentId, sessionId, listOf(target.localId)))
        }
    }

    /** Take an in-world object into inventory (DeRezObject Low 291, destination 4). */
    fun takeObject(localId: Long) {
        with(session) {
            requireConnected()
            val target = resolveWorldObjectTarget(localId, "take") ?: return
            val objFolder = _inventory.value.personalSystemFolderId(6) ?: UUID(0, 0)
            val activeGroup = _activeGroupId.value ?: UUID(0, 0)
            val txId = UUID.randomUUID()
            pendingDeRezFolders[txId] = PendingDeRez(
                destFolderId = objFolder.takeIf { it != Messages.NULL_UUID },
                destFolderType = 6,
            )
            if (objFolder != Messages.NULL_UUID) {
                markInventoryFolderStale(objFolder)
            }
            circuit!!.send(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(target.localId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objFolder,
                    groupId = activeGroup,
                    transactionId = txId,
                ),
            )
        }
    }

    /** Client-side identity fence for automated unpack cleanup; never sends a delete. */
    fun takeObjectIfCurrent(
        localId: Long,
        expectedFullId: UUID,
        expectedAgentId: UUID,
        expectedSessionId: UUID,
        expectedRegionHandle: Long,
    ): Boolean {
        with(session) {
            val expectedCircuit = circuit ?: return false

            fun matchesCurrentObject(): Boolean {
                if (_state.value != ConnectionState.CONNECTED || circuit !== expectedCircuit ||
                    expectedCircuit.isClosed || agentIdBacking != expectedAgentId ||
                    sessionIdBacking != expectedSessionId || _region.value?.handle != expectedRegionHandle ||
                    expectedRegionHandle == 0L || expectedFullId == Messages.NULL_UUID
                ) {
                    return false
                }
                val obj = scene.get(localId) ?: return false
                if (obj.fullId != expectedFullId || obj.parentId != 0L || obj.isAvatar || scene.attachmentRoot(obj) != null) return false
                val owner = obj.ownerId ?: objectProperties.value[expectedFullId]?.ownerId
                return owner == expectedAgentId
            }
            if (!matchesCurrentObject()) return false
            val objFolder = _inventory.value.personalSystemFolderId(6) ?: Messages.NULL_UUID
            // The server's Objects destination must be established for an automated return.
            if (objFolder == Messages.NULL_UUID) return false
            val txId = UUID.randomUUID()
            val message = Messages.deRezObject(
                agentId = expectedAgentId,
                sessionId = expectedSessionId,
                localIds = listOf(localId),
                destination = Messages.DEST_TAKE_TO_INVENTORY,
                destFolderId = objFolder,
                groupId = _activeGroupId.value ?: Messages.NULL_UUID,
                transactionId = txId,
            )
            // Revalidate immediately before dispatch and use the captured circuit, never a replacement.
            if (!matchesCurrentObject()) return false
            pendingDeRezFolders[txId] = PendingDeRez(destFolderId = objFolder, destFolderType = 6)
            markInventoryFolderStale(objFolder)
            if (!matchesCurrentObject()) {
                val _ = pendingDeRezFolders.remove(txId)
                return false
            }
            expectedCircuit.send(message)
            return true
        }
    }

    /** Take a copy of an in-world object into inventory (DeRezObject Low 291, destination 1). */
    fun takeCopyObject(localId: Long) {
        with(session) {
            requireConnected()
            val target = resolveWorldObjectTarget(localId, "take a copy of") ?: return
            val objFolder = _inventory.value.personalSystemFolderId(6) ?: UUID(0, 0)
            val activeGroup = _activeGroupId.value ?: UUID(0, 0)
            val txId = UUID.randomUUID()
            pendingDeRezFolders[txId] = PendingDeRez(
                destFolderId = objFolder.takeIf { it != Messages.NULL_UUID },
                destFolderType = 6,
            )
            if (objFolder != Messages.NULL_UUID) {
                markInventoryFolderStale(objFolder)
            }
            circuit!!.send(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(target.localId),
                    destination = Messages.DEST_TAKE_COPY,
                    destFolderId = objFolder,
                    groupId = activeGroup,
                    transactionId = txId,
                ),
            )
        }
    }

    /** Return an in-world object to its owner (DeRezObject Low 291, destination 9). */
    fun returnObject(localId: Long) {
        with(session) {
            requireConnected()
            val target = resolveWorldObjectTarget(localId, "return") ?: return
            val lostAndFoundFolder = _inventory.value.personalSystemFolderId(16)?.takeIf { it != Messages.NULL_UUID }
            val ownerId = target.obj?.ownerId?.takeIf { it != Messages.NULL_UUID }
                ?: target.obj?.fullId?.let { _objectOwners.value[it] }?.takeIf { it != Messages.NULL_UUID }
            val refreshLocalFolder = ownerId == null || ownerId == agentId
            val activeGroup = _activeGroupId.value ?: UUID(0, 0)
            val txId = UUID.randomUUID()
            pendingDeRezFolders[txId] = PendingDeRez(
                destFolderId = lostAndFoundFolder,
                destFolderType = 16,
                refreshLocalFolder = refreshLocalFolder,
            )
            if (refreshLocalFolder && lostAndFoundFolder != null) {
                markInventoryFolderStale(lostAndFoundFolder)
            }
            circuit!!.send(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(target.localId),
                    destination = Messages.DEST_RETURN_TO_OWNER,
                    destFolderId = UUID(0, 0),
                    groupId = activeGroup,
                    transactionId = txId,
                ),
            )
        }
    }

    /** Move an in-world object to Trash (DeRezObject Low 291, destination 6). */
    fun trashObject(localId: Long) {
        with(session) {
            requireConnected()
            val target = resolveWorldObjectTarget(localId, "trash") ?: return
            val trashFolder = _inventory.value.personalSystemFolderId(14) ?: UUID(0, 0)
            val activeGroup = _activeGroupId.value ?: UUID(0, 0)
            val txId = UUID.randomUUID()
            pendingDeRezFolders[txId] = PendingDeRez(
                destFolderId = trashFolder.takeIf { it != Messages.NULL_UUID },
                destFolderType = 14,
            )
            if (trashFolder != Messages.NULL_UUID) {
                markInventoryFolderStale(trashFolder)
            }
            circuit!!.send(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(target.localId),
                    destination = Messages.DEST_TRASH,
                    destFolderId = trashFolder,
                    groupId = activeGroup,
                    transactionId = txId,
                ),
            )
        }
    }

    /** Edit an object's world position, rotation, and/or scale (MultipleObjectUpdate Medium 2). */
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null) {
        with(session) {
            requireConnected()
            if (position == null && rotationXyz == null && scale == null) return
            circuit!!.send(Messages.multipleObjectUpdate(agentId, sessionId, localId, position, rotationXyz, scale))
            scene.updateObjectLocal(localId) { obj ->
                obj.copy(
                    position = position ?: obj.position,
                    rotation = rotationXyz?.let { Quat.fromPacked(it.x, it.y, it.z) } ?: obj.rotation,
                    scale = scale ?: obj.scale,
                )
            }
        }
    }

    /**
     * Edit multiple objects' transforms in MTU-safe `MultipleObjectUpdate` (Medium 2) batches and
     * apply optimistic local updates in [scene].
     */
    fun editObjectTransformsBatch(updates: List<Messages.ObjectTransformUpdate>) {
        with(session) {
            requireConnected()
            val packets = Messages.multipleObjectUpdateBatch(agentId, sessionId, updates)
            if (packets.isEmpty()) return
            for (packet in packets) {
                circuit!!.send(packet)
            }
            for (update in updates) {
                if (update.position == null && update.rotationXyz == null && update.scale == null) continue
                scene.updateObjectLocal(update.localId) { obj ->
                    obj.copy(
                        position = update.position ?: obj.position,
                        rotation = update.rotationXyz?.let { Quat.fromPacked(it.x, it.y, it.z) } ?: obj.rotation,
                        scale = update.scale ?: obj.scale,
                    )
                }
            }
        }
    }

    /** Request full `ObjectProperties` (Medium 9) metadata for [localId] via `ObjectSelect` (Low 110). */
    fun inspectObject(localId: Long) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.objectSelect(agentId, sessionId, listOf(localId)))
        }
    }

    fun deselectObject(localId: Long) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            circuit?.send(Messages.objectDeselect(agentId, sessionId, listOf(localId)))
        }
    }

    /** Resolve the preferred shopping delivery parent folder (Received Items `typeDefault == 50`, Objects `6`, or root). */
    fun receivedItemsOrObjectsFolderId(): UUID {
        with(session) {
            val inv = _inventory.value
            return inv.receivedItemsFolderId()
                ?: inv.personalSystemFolderId(6)
                ?: inv.rootId
                ?: UUID(0, 0)
        }
    }

    private fun prepareObjectPurchase(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        objectName: String,
        objectId: UUID?,
    ): PreparedObjectPurchase {
        with(session) {
            if (saleType !in 1..3 || salePrice < 0) {
                return PreparedObjectPurchase.Rejected(
                    BuyObjectResult.InvalidSale(InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE),
                )
            }
            val currentBalance = _balance.value
            if (salePrice > 0 && currentBalance != null && currentBalance < salePrice) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        "Insufficient L$ balance (need L$$salePrice, have L$$currentBalance).",
                        typedReason = SessionNoticeReason.InsufficientLindenBalance(salePrice, currentBalance),
                    ),
                )
                return PreparedObjectPurchase.Rejected(BuyObjectResult.InsufficientBalance(currentBalance, salePrice))
            }
            val rawObj = scene.get(localId)
            val rootObj = rawObj?.let { scene.linksetRoot(it) }
            // A local prim ID can be recycled; an explicit preview UUID must still match.
            if (objectId != null &&
                (objectId != rawObj?.fullId && objectId != rootObj?.fullId ||
                    rootObj != null && rootObj.fullId == null)
            ) {
                return PreparedObjectPurchase.Rejected(
                    BuyObjectResult.InvalidSale(InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE),
                )
            }
            val targetLocalId = rootObj?.localId ?: localId
            val resolvedObjectId = if (rootObj != null && rootObj.localId != localId) {
                rootObj.fullId ?: objectId
            } else {
                objectId ?: rawObj?.fullId
            }
            val resolvedName = objectName.ifBlank {
                resolvedObjectId?.let { objectPropertiesBacking[it]?.name?.takeIf { n -> n.isNotBlank() } ?: names[it] } ?: "Object"
            }
            return PreparedObjectPurchase.Ready(
                targetLocalId = targetLocalId,
                resolvedObjectId = resolvedObjectId,
                resolvedName = resolvedName,
                baseFolder = receivedItemsOrObjectsFolderId(),
            )
        }
    }

    private fun resolveDirectPurchaseFolder(saleType: Int, baseFolder: UUID): UUID = with(session) {
        if (saleType == 2) {
            baseFolder
        } else {
            _inventory.value.personalSystemFolderId(6) ?: baseFolder
        }
    }

    private fun dispatchObjectPurchase(
        prepared: PreparedObjectPurchase.Ready,
        saleType: Int,
        salePrice: Int,
        destFolderId: UUID,
    ): BuyObjectResult.Sent {
        with(session) {
            val activeGroup = _activeGroupId.value ?: Messages.NULL_UUID
            val notice = if (salePrice > 0) {
                PaymentNotice(
                    id = nextId(),
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.SENT,
                    targetId = prepared.resolvedObjectId,
                    targetName = prepared.resolvedName,
                    isResident = false,
                    ownerName = prepared.resolvedObjectId?.let { knownObjectOwnerName(it) },
                    amount = salePrice,
                    description = "Object purchase (${when (saleType) {
                        1 -> "Original"
                        2 -> "Copy"
                        3 -> "Contents"
                        else -> "Sale"
                    }})",
                    timestampMs = clock(),
                ).also { created ->
                    _paymentNotices.update { (listOf(created) + it).take(MAX_PAYMENT_NOTICES) }
                }
            } else {
                null
            }
            val reconciliationFolders = when (saleType) {
                2 -> listOf(destFolderId)
                3 -> listOf(destFolderId, prepared.baseFolder)
                else -> emptyList()
            }
            sendAcceptAndAwaitInventoryDelivery(targetFolders = reconciliationFolders) {
                circuit!!.send(
                    Messages.objectBuy(
                        agentId = agentId,
                        sessionId = sessionId,
                        localId = prepared.targetLocalId,
                        saleType = saleType,
                        salePrice = salePrice,
                        categoryId = destFolderId,
                        groupId = activeGroup,
                    ),
                )
            }
            circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
            system("Purchase request sent for ${prepared.resolvedName} (L$$salePrice)")
            return BuyObjectResult.Sent(destinationFolderId = destFolderId, notice = notice)
        }
    }

    /**
     * Buy an in-world object marked for sale (`ObjectBuy`, Low 102) with local balance validation,
     * `PaymentNotice` logging, `MoneyBalanceRequest` refresh, and named folder creation via
     * `InventoryRepository` for `Contents` (`saleType == 3`) purchases.
     */
    suspend fun buyObjectAsync(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        objectName: String = "",
        objectId: UUID? = null,
    ): BuyObjectResult {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                return BuyObjectResult.Disconnected
            }
            val prepared = when (val result = prepareObjectPurchase(localId, saleType, salePrice, objectName, objectId)) {
                is PreparedObjectPurchase.Rejected -> return result.result
                is PreparedObjectPurchase.Ready -> result
            }
            val purchaseCircuit = circuit
            val destFolderId = if (saleType == 3) {
                if (prepared.baseFolder != UUID(0, 0)) {
                    try {
                        createInventoryFolderAsync(prepared.baseFolder, prepared.resolvedName)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                "Could not create purchase folder for ${prepared.resolvedName}; delivering to Received Items.",
                                typedReason = SessionNoticeReason.InventoryMutationFailed(
                                    InventoryMutationOp.CREATE_FOLDER,
                                    e.message,
                                ),
                            ),
                        )
                        prepared.baseFolder
                    }
                } else {
                    prepared.baseFolder
                }
            } else {
                resolveDirectPurchaseFolder(saleType, prepared.baseFolder)
            }
            // Folder creation may suspend while the simulator/account changes or the local ID is reused.
            // Never dispatch the purchase or log a payment against a replacement circuit/object.
            if (_state.value != ConnectionState.CONNECTED || circuit !== purchaseCircuit) {
                return BuyObjectResult.Disconnected
            }
            if (prepared.resolvedObjectId != null &&
                scene.get(prepared.targetLocalId)?.fullId != prepared.resolvedObjectId
            ) {
                return BuyObjectResult.InvalidSale(InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE)
            }
            return dispatchObjectPurchase(prepared, saleType, salePrice, destFolderId)
        }
    }

    /** Buy an in-world object marked for sale (`ObjectBuy` Low 102). Validates `_balance` locally before sending. */
    fun buyObject(localId: Long, saleType: Int, salePrice: Int, objectName: String = "", objectId: UUID? = null): BuyObjectResult {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                requireConnected()
                return BuyObjectResult.Disconnected
            }
            val prepared = when (val result = prepareObjectPurchase(localId, saleType, salePrice, objectName, objectId)) {
                is PreparedObjectPurchase.Rejected -> return result.result
                is PreparedObjectPurchase.Ready -> result
            }
            if (saleType == 3) {
                return try {
                    runBlocking {
                        buyObjectAsync(
                            localId = prepared.targetLocalId,
                            saleType = saleType,
                            salePrice = salePrice,
                            objectName = objectName,
                            objectId = prepared.resolvedObjectId,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    _notices.tryEmit(
                        ViewerNotice.Error(
                            "Object purchase failed for ${prepared.resolvedName}: ${e.message ?: e::class.simpleName}",
                            typedReason = SessionNoticeReason.PaymentFailed(e.message),
                        ),
                    )
                    throw e
                }
            }
            val destFolderId = resolveDirectPurchaseFolder(saleType, prepared.baseFolder)
            return dispatchObjectPurchase(prepared, saleType, salePrice, destFolderId)
        }
    }

    /** Rename or update description on a modifiable object (`ObjectName` / `ObjectDescription`). */
    fun renameObject(localId: Long, name: String, description: String) {
        with(session) {
            requireConnected()
            val cleanName = name.trim().take(63)
            val cleanDesc = description.trim().take(127)
            if (cleanName.isNotEmpty()) {
                circuit!!.send(Messages.objectName(agentId, sessionId, localId, cleanName))
            }
            circuit!!.send(Messages.objectDescription(agentId, sessionId, localId, cleanDesc))
            scene.get(localId)?.fullId?.let { oid ->
                if (cleanName.isNotEmpty()) {
                    names[oid] = cleanName
                    knownNamesDirty.set(false)
                    _knownNames.value = names.toMap()
                }
                val updated = objectPropertiesBacking.computeIfPresent(oid) { _, cur ->
                    cur.copy(name = cleanName.ifEmpty { cur.name }, description = cleanDesc)
                }
                if (updated != null) {
                    objectPropertiesDirty.set(false)
                    _objectProperties.value = objectPropertiesBacking.toMap()
                }
            }
            system("Updated object metadata")
        }
    }
}

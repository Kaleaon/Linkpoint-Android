package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.MeshSliceDownloader
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.requestTaskInventoryImpl(localId: Long) {
    requireConnected()
    scene.get(localId)?.fullId?.let { objId ->
        putTaskInventoryState(objId, TaskInventoryLoadState.Loading)
    }
    circuit!!.send(Messages.requestTaskInventory(agentId, sessionId, localId))
}

internal fun ViewerSession.requireCanModifyTaskObject(
    localId: Long? = null,
    objectId: UUID? = null,
    message: String = "You do not have modify permission for this object.",
) {
    val resolvedObjectId = objectId ?: localId?.let { scene.get(it)?.fullId }
    val properties = resolvedObjectId?.let { objectPropertiesBacking[it] ?: _objectProperties.value[it] }
    if (!ObjectPermissionsLogic.canControlTaskScripts(properties, selfId, _activeGroupId.value)) {
        _notices.tryEmit(ViewerNotice.Error(message, typedReason = SessionNoticeReason.NoModifyPermissionForObject))
        throw IllegalArgumentException(message)
    }
}

internal fun ViewerSession.scheduleTaskInventoryRefresh(
    localId: Long,
    expectedCircuit: Circuit,
    reqAgentId: UUID = this@scheduleTaskInventoryRefresh.agentId,
    reqSessionId: UUID = this@scheduleTaskInventoryRefresh.sessionId,
    delayMs: Long = TASK_INVENTORY_REFRESH_DELAY_MS,
) {
    val refreshJob = scope.launch(start = CoroutineStart.LAZY) {
        delay(delayMs)
        if (_state.value == ConnectionState.CONNECTED && circuit === expectedCircuit) {
            expectedCircuit.send(Messages.requestTaskInventory(reqAgentId, reqSessionId, localId))
        }
    }
    taskInventoryRefreshJobs.put(localId, refreshJob)?.cancel()
    val _ = refreshJob.invokeOnCompletion {
        val _ = taskInventoryRefreshJobs.remove(localId, refreshJob)
    }
    val _ = refreshJob.start()
}

/** Rez a new default LSL script inside an in-world prim (`RezScript`, Low 304) and refresh its contents. */
internal fun ViewerSession.createTaskScriptImpl(
    localId: Long,
    name: String = "New Script",
    enabled: Boolean = true,
) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    requireCanModifyTaskObject(localId)
    val expectedCircuit = circuit!!
    val reqAgentId = agentId
    val reqSessionId = sessionId
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val scriptDefaults = defaultCreationPermissions().scripts
    expectedCircuit.send(
        Messages.rezScript(
            agentId = reqAgentId,
            sessionId = reqSessionId,
            localId = localId,
            groupId = activeGroup,
            enabled = enabled,
            name = name,
            groupMask = scriptDefaults.groupMask,
            everyoneMask = scriptDefaults.everyoneMask,
            nextOwnerMask = scriptDefaults.nextOwnerMask,
        ),
    )
    scheduleTaskInventoryRefresh(
        localId = localId,
        expectedCircuit = expectedCircuit,
        reqAgentId = reqAgentId,
        reqSessionId = reqSessionId,
    )
    system(SystemChatReason.CreatedScriptInObject(name, localId))
}

private fun ViewerSession.scheduleTaskDropFolderRefresh(
    folderId: UUID,
    expectedCircuit: Circuit,
    delayMs: Long = TASK_INVENTORY_REFRESH_DELAY_MS,
) {
    val refreshJob = scope.launch(start = CoroutineStart.LAZY) {
        delay(delayMs)
        if (_state.value == ConnectionState.CONNECTED && circuit === expectedCircuit) {
            try {
                fetchInventoryFolder(folderId, force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Best-effort reconciliation; source folder remains marked stale for manual retry.
            }
        }
    }
    taskDropFolderRefreshJobs.put(folderId, refreshJob)?.cancel()
    val _ = refreshJob.invokeOnCompletion {
        val _ = taskDropFolderRefreshJobs.remove(folderId, refreshJob)
    }
    val _ = refreshJob.start()
}

/** Copy an inventory item into an in-world prim's contents (`UpdateTaskInventory`, Low 286) and refresh its contents. */
internal fun ViewerSession.copyInventoryToTaskImpl(localId: Long, item: InventoryItem) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    val invState = _inventory.value
    val currentItem = invState.findItem(item.id) ?: item
    requireNotLibraryItem(currentItem, "Library items are read-only and cannot be added to objects.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.ADD_TO_OBJECT))
    require(!currentItem.isLink) { "Inventory links cannot be added to objects." }
    require(!invState.isItemInTrash(currentItem)) { "Move this item out of Trash before adding it to an object." }
    requireItemNotInCurrentOutfit(
        currentItem,
        "Items in Current Outfit cannot be added to objects directly.",
        SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.ADD_TO_OBJECT),
    )
    require(InventoryItem.isTaskDroppableAssetType(currentItem.assetType)) {
        "This item type cannot be added to objects."
    }
    requireNoCopyDepartureAllowed(
        resolved = currentItem,
        action = NoCopyDepartureAction.ADD_TO_OBJECT,
        inventory = invState,
    )
    requireCanModifyTaskObject(localId)
    val targetObject = scene.get(localId)
    val targetProperties = targetObject?.fullId?.let {
        objectPropertiesBacking[it] ?: _objectProperties.value[it]
    }
    val dropTarget = ObjectPermissionsLogic.classifyTaskDropTarget(
        objectProperties = targetProperties,
        objectOwnerId = targetObject?.ownerId,
        agentId = selfId,
    )
    when (
        ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
            target = dropTarget,
            canOwnerTransfer = currentItem.canOwnerTransfer,
            rlvaAllowsRez = rlva.canRez(),
            rlvaAllowsShare = rlva.canShare(dropTarget.recipientOwnerId),
        )
    ) {
        ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE -> Unit

        ObjectPermissionsLogic.TaskDropEligibility.RLVA_REZ_RESTRICTED -> {
            val msg = "Rezzing objects is blocked by RLVa restrictions."
            _notices.tryEmit(
                ViewerNotice.Error(
                    msg,
                    typedReason = SessionNoticeReason.RlvaRezRestricted,
                ),
            )
            throw IllegalArgumentException(msg)
        }

        ObjectPermissionsLogic.TaskDropEligibility.RLVA_SHARE_RESTRICTED -> {
            val msg = "Sharing inventory is blocked by RLVa restrictions."
            _notices.tryEmit(
                ViewerNotice.Error(
                    msg,
                    typedReason = SessionNoticeReason.RlvaShareRestricted,
                ),
            )
            throw IllegalArgumentException(msg)
        }

        ObjectPermissionsLogic.TaskDropEligibility.NO_TRANSFER_PERMISSION -> {
            val msg = "Cannot add ${currentItem.name} to an object you do not own because it is no-transfer."
            _notices.tryEmit(
                ViewerNotice.Error(
                    msg,
                    typedReason = SessionNoticeReason.NoTransferPermissionForObjectDrop(currentItem.name),
                ),
            )
            throw IllegalArgumentException(msg)
        }
    }
    val expectedCircuit = circuit!!
    val reqAgentId = agentId
    val reqSessionId = sessionId
    expectedCircuit.send(Messages.updateTaskInventory(reqAgentId, reqSessionId, localId, currentItem))
    val shouldRefreshSourceFolder = !currentItem.canOwnerCopy && currentItem.parentId != Messages.NULL_UUID
    if (shouldRefreshSourceFolder) {
        markInventoryFolderStale(currentItem.parentId)
    }
    scheduleTaskInventoryRefresh(
        localId = localId,
        expectedCircuit = expectedCircuit,
        reqAgentId = reqAgentId,
        reqSessionId = reqSessionId,
    )
    if (shouldRefreshSourceFolder) {
        scheduleTaskDropFolderRefresh(
            folderId = currentItem.parentId,
            expectedCircuit = expectedCircuit,
        )
    }
    system(
        SystemChatReason.DroppedItemIntoObject(
            itemName = currentItem.name,
            localId = localId,
            copied = currentItem.canOwnerCopy,
        ),
    )
}

/**
 * Update a task inventory item's permission masks (`UpdateTaskInventory`, Low 286),
 * sanitizing via [ObjectPermissionsLogic] and scheduling a task inventory refresh.
 */
internal fun ViewerSession.updateTaskInventoryItemPermissionsImpl(
    localId: Long,
    objectId: UUID,
    item: TaskInventoryItem,
    desiredNextOwnerMask: Long,
    desiredGroupMask: Long? = null,
    desiredEveryoneMask: Long? = null,
) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId, objectId = objectId)) return
    val expectedCircuit = circuit!!
    val reqAgentId = agentId
    val reqSessionId = sessionId
    val current = TaskPermissionUpdatePolicy.currentItem(
        actualObjectId = scene.get(localId)?.fullId,
        expectedObjectId = objectId,
        inventoryState = taskInventoryStates.value[objectId],
        requestedItem = item,
    ) ?: throw IllegalArgumentException("Object or task inventory changed; refresh contents before editing permissions.")
    requireCanModifyTaskObject(localId, objectId)
    val properties = objectPropertiesBacking[objectId] ?: _objectProperties.value[objectId]
    if (!TaskPermissionUpdatePolicy.canEdit(properties, current, selfId, _activeGroupId.value)) {
        val message = "You do not have modify permission for this item."
        _notices.tryEmit(ViewerNotice.Error(message, typedReason = SessionNoticeReason.NoModifyPermissionForObject))
        throw IllegalArgumentException(message)
    }
    val sanitizedNextOwnerMask = TaskPermissionUpdatePolicy.exactNextOwnerMask(current, desiredNextOwnerMask)
        ?: throw IllegalArgumentException("The requested permission preset cannot be applied to this item.")
    val sanitizedGroupMask = desiredGroupMask?.let {
        ObjectPermissionsLogic.sanitizeTaskItemGroupMask(ownerMask = current.ownerMask, desiredGroupMask = it)
    } ?: current.groupMask
    val sanitizedEveryoneMask = desiredEveryoneMask?.let {
        ObjectPermissionsLogic.sanitizeTaskItemEveryoneMask(ownerMask = current.ownerMask, desiredEveryoneMask = it)
    } ?: current.everyoneMask
    // Recheck identity after preparation. Never send a cached item through a new circuit
    // or a local ID that now denotes a different object.
    val packet = Messages.updateTaskInventory(
        agentId = reqAgentId,
        sessionId = reqSessionId,
        localId = localId,
        item = current,
        nextOwnerMask = sanitizedNextOwnerMask,
        groupMask = sanitizedGroupMask,
        everyoneMask = sanitizedEveryoneMask,
    )
    require(
        _state.value == ConnectionState.CONNECTED &&
            circuit === expectedCircuit && reqAgentId == agentId && reqSessionId == sessionId &&
            TaskPermissionUpdatePolicy.currentItem(
                actualObjectId = scene.get(localId)?.fullId,
                expectedObjectId = objectId,
                inventoryState = taskInventoryStates.value[objectId],
                requestedItem = current,
            ) != null,
    ) { "Object or task inventory changed; refresh contents before editing permissions." }
    expectedCircuit.send(packet)
    scheduleTaskInventoryRefresh(
        localId = localId,
        expectedCircuit = expectedCircuit,
        reqAgentId = reqAgentId,
        reqSessionId = reqSessionId,
    )
    system(SystemChatReason.RequestedObjectItemPermissionUpdate(item.name, localId))
}

internal suspend fun ViewerSession.bulkUpdateTaskInventoryPermissionsImpl(
    selectedLocalId: Long,
    includeLinkset: Boolean,
    assetTypes: Set<Int>,
    desiredNextOwnerMask: Long,
    shareWithGroup: Boolean,
    allowEveryoneCopy: Boolean,
    packetDelayMs: Long = BULK_TASK_INVENTORY_PACKET_DELAY_MS,
    inventoryFetchTimeoutMs: Long = BULK_TASK_INVENTORY_FETCH_TIMEOUT_MS,
    inventoryFetchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    onProgress: (BulkContentPermissionsProgress) -> Unit = {},
): BulkContentPermissionsResult = executeBulkUpdateTaskInventoryPermissions(
    selectedLocalId = selectedLocalId,
    includeLinkset = includeLinkset,
    assetTypes = assetTypes,
    desiredNextOwnerMask = desiredNextOwnerMask,
    shareWithGroup = shareWithGroup,
    allowEveryoneCopy = allowEveryoneCopy,
    packetDelayMs = packetDelayMs,
    inventoryFetchTimeoutMs = inventoryFetchTimeoutMs,
    inventoryFetchConcurrency = inventoryFetchConcurrency,
    onProgress = onProgress,
)

internal fun ViewerSession.removeTaskInventoryItemImpl(localId: Long, objectId: UUID, itemId: UUID) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId, objectId = objectId)) return
    val expectedCircuit = circuit!!
    val reqAgentId = agentId
    val reqSessionId = sessionId
    require(objectId != Messages.NULL_UUID && scene.get(localId)?.fullId == objectId) {
        "Object changed; refresh contents before deleting items."
    }
    requireCanModifyTaskObject(localId, objectId)
    expectedCircuit.send(Messages.removeTaskInventory(reqAgentId, reqSessionId, localId, itemId))
    val updatedItems = taskInventoriesBacking.computeIfPresent(objectId) { _, existing ->
        existing.filterNot { it.itemId == itemId }
    }
    if (updatedItems != null) {
        _taskInventories.value = taskInventoriesBacking.toMap()
        putTaskInventoryState(objectId, TaskInventoryLoadState.Loaded(updatedItems))
    }
    synchronized(scriptRunningStatesLock) {
        if (scriptRunningStatesBacking.remove(objectId to itemId) != null) {
            _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
        }
    }
    scheduleTaskInventoryRefresh(
        localId = localId,
        expectedCircuit = expectedCircuit,
        reqAgentId = reqAgentId,
        reqSessionId = reqSessionId,
    )
}

internal fun ViewerSession.queryScriptRunningImpl(objectId: UUID, itemId: UUID) {
    requireConnected()
    val activeCircuit = circuit ?: return
    activeCircuit.send(Messages.getScriptRunning(agentId, sessionId, objectId, itemId))
}

internal fun ViewerSession.setScriptRunningImpl(objectId: UUID, itemId: UUID, running: Boolean): Boolean {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = objectId)) return false
    requireCanModifyTaskObject(objectId = objectId)
    val expectedCircuit = circuit!!
    val reqAgentId = agentId
    val reqSessionId = sessionId
    expectedCircuit.send(Messages.setScriptRunning(reqAgentId, reqSessionId, objectId, itemId, running))
    synchronized(scriptRunningStatesLock) {
        val key = objectId to itemId
        val cur = scriptRunningStatesBacking[key]
        val next = cur?.copy(running = running) ?: ScriptRunStatus(objectId, itemId, running = running, mono = true)
        scriptRunningStatesBacking[key] = next
        _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
    }
    scope.launch {
        delay(150L)
        if (_state.value == ConnectionState.CONNECTED && circuit === expectedCircuit) {
            expectedCircuit.send(Messages.getScriptRunning(reqAgentId, reqSessionId, objectId, itemId))
        }
    }
    return true
}

internal fun ViewerSession.resetScriptImpl(objectId: UUID, itemId: UUID): Boolean {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = objectId)) return false
    requireCanModifyTaskObject(objectId = objectId)
    circuit!!.send(Messages.scriptReset(agentId, sessionId, objectId, itemId))
    system(SystemChatReason.ResetScript)
    return true
}

/**
 * Fetch the UTF-8 text of a Notecard (`assetType == 7`) or LSL Script (`assetType == 10`)
 * via the region's `ViewerAsset` capability (with disk cache support).
 */
internal suspend fun ViewerSession.fetchAssetTextImpl(assetId: UUID, assetType: Int): String {
    if (assetType == 10) requireRlvaCanViewScript()
    if (isSentinelTextAssetId(assetId)) {
        throw java.io.IOException("This asset has no readable asset ID.")
    }
    if (assetType == 7) return readNotecard(assetId).first
    if (assetType == FT_LANDMARK) {
        return String(fetchLandmarkAssetBytes(assetId, timeoutMs = 20_000), Charsets.UTF_8)
    }
    val paramName = when (assetType) {
        10 -> "lsltext_id"
        else -> "asset_id"
    }
    val cacheKey = if (assetType == 10) scriptAssetCacheKey(assetId) else "${paramName}_$assetId"
    val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
    val bytes = if (cached != null) {
        cached
    } else {
        requireConnected()
        val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
            ?: throw java.io.IOException("This region does not advertise ViewerAsset")
        val expectedDirGen = assetDiskCache?.dirGeneration()
        val url = viewerAssetUrl(cap, paramName, assetId)
        val r = http.get(url, mapOf("Accept" to "application/octet-stream"), 20_000)
        if (!r.ok) throw java.io.IOException("Asset download failed (HTTP ${r.status})")
        withContext(Dispatchers.IO) {
            assetDiskCache?.put(cacheKey, r.body, expectedDirGeneration = expectedDirGen)
        }
        r.body
    }
    return String(bytes, Charsets.UTF_8)
}

/**
 * Fetch raw JPEG 2000 texture bytes for `.oxp` backup export, checking the disk cache first,
 * then HTTP `GetTexture` / `ViewerAsset`, and finally UDP `RequestImage` fallback.
 */
internal suspend fun ViewerSession.fetchRawTextureBytesForExportImpl(textureId: UUID): ByteArray? {
    requireRlvaCanViewTexture()
    // The null UUID and Bakes on Mesh sentinels name no texture asset:
    // never serve a poisoned disk entry or download ?texture_id= for
    // one. The blank and built-in invisible textures stay fetchable --
    // they are real texture assets a face can legitimately carry.
    if (textureId.mostSignificantBits == 0L && textureId.leastSignificantBits == 0L) return null
    if (AvatarTextureSlots.isBomSentinel(textureId)) return null
    val cacheKey = textureAssetCacheKey(textureId)
    val rawTextureCache = textureDiskCache ?: assetDiskCache
    val cached = withContext(Dispatchers.IO) { rawTextureCache?.get(cacheKey) }
    if (cached != null && cached.isNotEmpty()) return cached
    if (_state.value != ConnectionState.CONNECTED) return null
    val expectedDirGen = rawTextureCache?.dirGeneration()
    val textureCap = (_capabilities.value["GetTexture"] ?: _capabilities.value["ViewerAsset"])?.takeIf { it.isNotBlank() }
    val bytes = if (textureCap != null) {
        val url = viewerAssetUrl(textureCap, "texture_id", textureId)
        val resp = try {
            http.get(url, mapOf("Accept" to "image/x-j2c, application/octet-stream"), 15_000)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (resp != null && resp.ok && resp.body.isNotEmpty()) {
            resp.body
        } else {
            fetchRawTextureBytesViaUdp(textureId)?.takeIf { it.isNotEmpty() }
        }
    } else {
        fetchRawTextureBytesViaUdp(textureId)?.takeIf { it.isNotEmpty() }
    }
    if (bytes != null) {
        withContext(Dispatchers.IO) {
            rawTextureCache?.put(cacheKey, bytes, expectedDirGeneration = expectedDirGen)
        }
    }
    return bytes
}

/**
 * Fetch raw `application/vnd.ll.mesh` bytes for COLLADA export, checking the disk cache first
 * and falling back to the verbatim [Caps.resolveMeshCapability] URL with `mesh_id`.
 */
internal suspend fun ViewerSession.fetchRawMeshBytesForExportImpl(meshId: UUID): ByteArray? {
    if (isSentinelTextAssetId(meshId)) return null
    val cacheKey = MeshSliceDownloader.legacyDiskKey(meshId)
    val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
    if (cached != null && cached.isNotEmpty()) return cached
    if (_state.value != ConnectionState.CONNECTED) return null
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val meshCap = Caps.resolveMeshCapability(_capabilities.value) ?: return null
    val url = viewerAssetUrl(meshCap, MeshSliceDownloader.QUERY_PARAM, meshId)
    val resp = try {
        http.get(url, mapOf("Accept" to "application/vnd.ll.mesh, application/octet-stream"), 20_000)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    val bytes = resp?.takeIf { it.ok && it.body.isNotEmpty() }?.body ?: return null
    withContext(Dispatchers.IO) {
        assetDiskCache?.put(cacheKey, bytes, expectedDirGeneration = expectedDirGen)
    }
    return bytes
}

/**
 * Fetch raw asset bytes (PBR material, sound, animation, notecard, or script) for `.oxp`
 * backup export via `ViewerAsset` HTTP capability with UDP `TransferRequest` fallback.
 */
internal suspend fun ViewerSession.fetchRawAssetBytesForExportImpl(assetId: UUID, assetType: Int): ByteArray? {
    if (assetType == 0 || assetType == 12 || assetType == 15 || assetType == 18 || assetType == 19) {
        return fetchRawTextureBytesForExport(assetId)
    }
    if (assetType == 7) requireRlvaCanViewNote()
    if (assetType == 10) requireRlvaCanViewScript()
    // Non-texture export (sound/notecard/script/animation/material):
    // the null UUID and the blank/invisible/default-avatar/BoM
    // texture sentinels can
    // never name such an asset, so refuse the full sentinel set before
    // any disk-cache serve or ViewerAsset/UDP fetch, matching the
    // notecard/landmark/LSL paths.
    if (isSentinelTextAssetId(assetId)) return null
    val paramName = when (assetType) {
        1, 17 -> "sound_id"
        7 -> "notecard_id"
        10 -> "lsltext_id"
        20 -> "animatn_id"
        57 -> "material_id"
        else -> "asset_id"
    }
    val cacheKey = if (assetType == 10) scriptAssetCacheKey(assetId) else "${paramName}_$assetId"
    val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
    if (cached != null && cached.isNotEmpty()) return cached
    if (_state.value != ConnectionState.CONNECTED) return null
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
    val bytes = if (cap != null) {
        val url = viewerAssetUrl(cap, paramName, assetId)
        val resp = try {
            http.get(url, mapOf("Accept" to "application/octet-stream"), 20_000)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (resp != null && resp.ok && resp.body.isNotEmpty()) {
            resp.body
        } else {
            fetchAssetBytesViaUdp(assetId, assetType)?.takeIf { it.isNotEmpty() }
        }
    } else {
        fetchAssetBytesViaUdp(assetId, assetType)?.takeIf { it.isNotEmpty() }
    }
    if (bytes != null) {
        withContext(Dispatchers.IO) {
            assetDiskCache?.put(cacheKey, bytes, expectedDirGeneration = expectedDirGen)
        }
    }
    return bytes
}

/**
 * Fetch the raw bytes of a task-inventory asset (such as a modifiable LSL script or prim
 * notecard whose asset UUID is masked to `UUID(0, 0)` by the simulator) via UDP
 * `TransferRequest` (`LLTST_SIM_INV_ITEM = 3`).
 *
 * Throws [java.io.IOException] if the simulator denies access, reports an error, or times out.
 */
internal suspend fun ViewerSession.fetchTaskAssetBytesImpl(
    taskId: UUID,
    itemId: UUID,
    assetType: Int = 10,
    ownerId: UUID? = null,
    assetId: UUID? = null,
): ByteArray {
    if (assetType == 0 || assetType == 12 || assetType == 15 || assetType == 18 || assetType == 19) {
        requireRlvaCanViewTexture()
    }
    if (assetType == 7) requireRlvaCanViewNote()
    if (assetType == 10) requireRlvaCanViewScript()
    // The null UUID and the blank/invisible/BoM texture sentinels can
    // never name a task prim or a task-inventory item: refuse before
    // sending a TransferRequest the simulator can only reject (or, for
    // a poisoned record, misroute). A sentinel owner falls back to the
    // agent like a null/masked owner, and a sentinel asset id is
    // treated as masked -- the transfer is identified by task + item,
    // exactly as when the simulator masks the asset UUID to UUID(0, 0).
    if (isSentinelTextAssetId(taskId)) {
        throw java.io.IOException("This task item has no readable task ID.")
    }
    if (isSentinelTextAssetId(itemId)) {
        throw java.io.IOException("This task item has no readable item ID.")
    }
    requireConnected()
    val c = circuit ?: throw java.io.IOException("Not connected to simulator")
    val transferId = UUID.randomUUID()
    val pending = PendingUdpTransfer(transferId)
    activeUdpTransfers[transferId] = pending
    var completed = false
    try {
        val effectiveOwner =
            ownerId?.takeUnless { isSentinelTextAssetId(it) } ?: agentId
        val effectiveAsset =
            assetId?.takeUnless { isSentinelTextAssetId(it) } ?: UUID(0L, 0L)
        c.send(
            Messages.transferSimInvItemRequest(
                transferId = transferId,
                agentId = agentId,
                sessionId = sessionId,
                ownerId = effectiveOwner,
                taskId = taskId,
                itemId = itemId,
                assetId = effectiveAsset,
                assetType = assetType,
            ),
        )
        val bytes = withTimeoutOrNull(udpTransferTimeoutMs) { pending.completion.await() }
        completed = pending.completion.isCompleted
        if (bytes != null) {
            return bytes
        }
        val (noun, capitalizedNoun) = when (assetType) {
            10 -> "script" to "Script"
            7 -> "notecard" to "Notecard"
            else -> "asset" to "Asset"
        }
        val status = pending.failureStatus
        val message = when (status) {
            Messages.TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS ->
                "Simulator denied access to this $noun (insufficient permissions)"

            Messages.TRANSFER_STATUS_UNKNOWN_SOURCE ->
                "$capitalizedNoun source was not found on the simulator"

            Messages.TRANSFER_STATUS_ABORT ->
                "Simulator aborted the $noun transfer"

            Messages.TRANSFER_STATUS_ERROR ->
                "Simulator reported an error while transferring the $noun"

            null ->
                "Timed out waiting for $noun transfer from simulator"

            else ->
                "$capitalizedNoun transfer failed (status $status)"
        }
        if (status == Messages.TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS) {
            throw InsufficientTransferPermissionsException(message)
        }
        throw java.io.IOException(message)
    } finally {
        val _ = activeUdpTransfers.remove(transferId, pending)
        if (!completed) {
            circuit?.send(Messages.transferAbort(transferId))
        }
    }
}

/**
 * Fetch the UTF-8 text of a task-inventory asset (such as a modifiable LSL script whose asset
 * UUID is masked to `UUID(0, 0)` by the simulator) via UDP `TransferRequest`
 * (`LLTST_SIM_INV_ITEM = 3`).
 *
 * Throws [java.io.IOException] if the simulator denies access, reports an error, or times out.
 */
internal suspend fun ViewerSession.fetchTaskAssetTextImpl(
    taskId: UUID,
    itemId: UUID,
    assetType: Int = 10,
    ownerId: UUID? = null,
    assetId: UUID? = null,
): String = run {
    if (assetType == 7) requireRlvaCanViewNote()
    if (assetType == 10) requireRlvaCanViewScript()
    String(
        fetchTaskAssetBytes(
            taskId = taskId,
            itemId = itemId,
            assetType = assetType,
            ownerId = ownerId,
            assetId = assetId,
        ),
        Charsets.UTF_8,
    )
}

/**
 * Fetch and parse a task-inventory notecard (`AT_NOTECARD = 7`), preserving any
 * `LLEmbeddedItems` block via [NotecardParser.parse].
 *
 * When [assetId] is present and non-null, fetches via the region's `ViewerAsset` capability
 * ([fetchNotecardByAssetId]). When [assetId] is null or masked (`NULL_UUID`), falls back to
 * UDP `TransferRequest` (`LLTST_SIM_INV_ITEM = 3`) via [fetchTaskAssetBytes].
 */
internal suspend fun ViewerSession.fetchTaskNotecardImpl(
    taskId: UUID,
    itemId: UUID,
    ownerId: UUID? = null,
    assetId: UUID? = null,
): ParsedNotecard {
    requireRlvaCanViewNote()
    // A sentinel asset id is masked, not readable: fall back to the
    // task transfer instead of failing the ViewerAsset fetch.
    val readableAssetId = assetId?.takeUnless { isSentinelTextAssetId(it) }
    if (readableAssetId != null) {
        return fetchNotecardByAssetId(readableAssetId)
    }
    val bytes = fetchTaskAssetBytes(
        taskId = taskId,
        itemId = itemId,
        assetType = 7,
        ownerId = ownerId,
        assetId = null,
    )
    return NotecardParser.parse(bytes)
}

/**
 * Save plain UTF-8 text into an in-world object's task-inventory notecard (`AT_NOTECARD = 7`)
 * via Second Life's standard two-step `UpdateNotecardTaskInventory` capability.
 *
 * Preserves any existing `LLEmbeddedItems` block by reusing [embeddedItemsBlock] when supplied
 * or fetching the existing task notecard when [preserveExistingEmbeddedItems] is true. Fails
 * closed with [java.io.IOException] if an existing asset cannot be loaded so embedded inventory
 * items are never silently stripped.
 */
internal suspend fun ViewerSession.saveTaskNotecardImpl(
    taskId: UUID,
    itemId: UUID,
    plainText: String,
    embeddedItemsBlock: ByteArray? = null,
    preserveExistingEmbeddedItems: Boolean = true,
    ownerId: UUID? = null,
    assetId: UUID? = null,
): UUID? {
    requireRlvaCanViewNote()
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = taskId)) {
        throw IllegalStateException("Editing objects is blocked by RLVa restrictions.")
    }
    requireCanModifyTaskObject(objectId = taskId)
    NotecardParser.requireValidBodyByteLength(plainText)
    val expectedCircuit = circuit
    val reqAgentId = agentId
    val reqSessionId = sessionId
    val loadedItem = (taskInventoriesBacking[taskId] ?: _taskInventories.value[taskId])
        ?.firstOrNull { it.itemId == itemId }
    if (loadedItem != null) {
        val properties = objectPropertiesBacking[taskId] ?: _objectProperties.value[taskId]
        if (!ObjectPermissionsLogic.canModifyTaskItem(properties, loadedItem, selfId, _activeGroupId.value)) {
            val message = "You do not have modify permission for this notecard."
            _notices.tryEmit(ViewerNotice.Error(message, typedReason = SessionNoticeReason.NoModifyPermissionForObject))
            throw IllegalArgumentException(message)
        }
    }
    val cap = _capabilities.value["UpdateNotecardTaskInventory"]?.takeIf { it.isNotBlank() }
        ?: throw java.io.IOException("This region does not advertise UpdateNotecardTaskInventory.")
    val effectiveOwnerId = ownerId ?: loadedItem?.ownerId
    val effectiveAssetId = assetId ?: loadedItem?.assetId
    val resolvedEmbeddedItemsBlock = when {
        embeddedItemsBlock != null -> embeddedItemsBlock

        !preserveExistingEmbeddedItems -> null

        else -> {
            try {
                fetchTaskNotecardImpl(
                    taskId = taskId,
                    itemId = itemId,
                    ownerId = effectiveOwnerId,
                    assetId = effectiveAssetId,
                ).embeddedItemsBlock
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw java.io.IOException(
                    "Could not load existing notecard before saving to preserve embedded items: ${e.message ?: "unknown error"}",
                    e,
                )
            }
        }
    }
    val expectedIdentity = snapshotSessionIdentity()
    val expectedGeneration = groupNoticeDigestConnectionGeneration.get()
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val expectedOrigin = snapshotCurrentOriginScope()
    val reqBody = Llsd.toXml(
        linkedMapOf<String, Any>(
            "task_id" to taskId,
            "item_id" to itemId,
        ),
    )
    val step1 = http.post(
        cap,
        reqBody.toByteArray(),
        "application/llsd+xml",
        mapOf("Accept" to "application/llsd+xml"),
        30_000,
    )
    if (!step1.ok) {
        throw java.io.IOException("Notecard update request failed (HTTP ${step1.status}).")
    }
    val m1 = Llsd.parseXml(step1.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed UpdateNotecardTaskInventory response.")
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
        if (isSameNotecardSession(expectedIdentity, expectedGeneration, expectedDirGen)) {
            withContext(Dispatchers.IO) {
                assetDiskCache?.put("notecard_$newAssetId", payload, expectedDirGeneration = expectedDirGen)
            }
            val updated = taskInventoriesBacking.computeIfPresent(taskId) { _, list ->
                list.map { if (it.itemId == itemId) it.copy(assetId = newAssetId) else it }
            }
            if (updated != null) {
                _taskInventories.value = taskInventoriesBacking.toMap()
                putTaskInventoryState(taskId, TaskInventoryLoadState.Loaded(updated))
            }
            onNotecardCached?.invoke(
                NotecardCachedEvent(
                    assetId = newAssetId,
                    originScope = expectedOrigin,
                    fromLocalCache = false,
                ),
            )
        }
    } else if (expectedCircuit != null) {
        val localId = scene.findByFullId(taskId)?.localId
        if (localId != null) {
            scheduleTaskInventoryRefresh(
                localId = localId,
                expectedCircuit = expectedCircuit,
                reqAgentId = reqAgentId,
                reqSessionId = reqSessionId,
            )
        }
    }
    return newAssetId
}

/**
 * Fetch raw Landmark asset bytes using the canonical disk cache key (`landmark_id_<uuid>`)
 * with read-only fallback to legacy `landmark_<uuid>` entries, bounded HTTP concurrency,
 * and in-flight request deduplication across Favorites and World Map resolution.
 */
internal suspend fun ViewerSession.fetchLandmarkAssetBytes(assetId: UUID, timeoutMs: Int): ByteArray {
    if (isSentinelTextAssetId(assetId)) {
        throw java.io.IOException("This landmark has no readable asset ID.")
    }
    val canonicalKey = "landmark_id_$assetId"
    val legacyKey = "landmark_$assetId"
    val cached = withContext(Dispatchers.IO) {
        assetDiskCache?.get(canonicalKey) ?: assetDiskCache?.get(legacyKey)
    }
    if (cached != null) return cached

    requireConnected()
    val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
        ?: throw java.io.IOException("This region does not advertise ViewerAsset")
    val url = viewerAssetUrl(cap, "landmark_id", assetId)

    val newDeferred = CompletableDeferred<ByteArray>()
    val existing = inFlightLandmarkFetches.putIfAbsent(assetId, newDeferred)
    if (existing != null) {
        return existing.await()
    }

    val expectedDirGen = assetDiskCache?.dirGeneration()
    val fetchJob = scope.launch(Dispatchers.IO) {
        try {
            val bytes = landmarkHttpSemaphore.withPermit {
                val r = http.get(url, mapOf("Accept" to "application/octet-stream"), timeoutMs)
                if (!r.ok) throw java.io.IOException("Asset download failed (HTTP ${r.status})")
                assetDiskCache?.put(canonicalKey, r.body, expectedDirGeneration = expectedDirGen)
                r.body
            }
            val _ = newDeferred.complete(bytes)
        } catch (e: CancellationException) {
            newDeferred.cancel(e)
            throw e
        } catch (t: Throwable) {
            val _ = newDeferred.completeExceptionally(t)
        } finally {
            val _ = inFlightLandmarkFetches.remove(assetId, newDeferred)
        }
    }
    val _ = newDeferred.invokeOnCompletion { cause ->
        if (cause is CancellationException) {
            fetchJob.cancel(cause)
        }
    }
    return newDeferred.await()
}

internal fun ViewerSession.cancelMapLandmarkResolutionJobs() {
    val jobs = ArrayList(mapLandmarkResolutionJobs)
    mapLandmarkResolutionJobs.clear()
    jobs.forEach { it.cancel() }
}

internal fun ViewerSession.cancelInFlightLandmarkFetches() {
    val pending = ArrayList(inFlightLandmarkFetches.values)
    inFlightLandmarkFetches.clear()
    pending.forEach { it.cancel() }
}

package app.linkpoint.core

import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.TaskPermissionUpdatePolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal const val BULK_TASK_INVENTORY_PACKET_DELAY_MS: Long = 50L
internal const val BULK_TASK_INVENTORY_FETCH_TIMEOUT_MS: Long = 10_000L
internal const val BULK_OBJECT_PROPERTIES_FETCH_TIMEOUT_MS: Long = 3_000L
private val ZERO_UUID = UUID(0L, 0L)

private data class ModifiableBulkPrim(
    val prim: SimObject,
    val objectId: UUID,
)

private data class BulkTaskItemTarget(
    val prim: SimObject,
    val objectId: UUID,
    val item: TaskInventoryItem,
)

private fun hasVerifiedPrimProperties(properties: ObjectInspectInfo?): Boolean = properties != null &&
    properties.ownerMask != 0L &&
    (
        properties.ownerId?.let { it != ZERO_UUID } == true ||
            properties.groupId?.let { it != ZERO_UUID } == true
        )

internal suspend fun ViewerSession.executeBulkUpdateTaskInventoryPermissions(
    selectedLocalId: Long,
    includeLinkset: Boolean,
    assetTypes: Set<Int>,
    desiredNextOwnerMask: Long,
    shareWithGroup: Boolean,
    allowEveryoneCopy: Boolean,
    packetDelayMs: Long = BULK_TASK_INVENTORY_PACKET_DELAY_MS,
    inventoryFetchTimeoutMs: Long = BULK_TASK_INVENTORY_FETCH_TIMEOUT_MS,
    propertyFetchTimeoutMs: Long = minOf(inventoryFetchTimeoutMs, BULK_OBJECT_PROPERTIES_FETCH_TIMEOUT_MS),
    inventoryFetchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    onProgress: (BulkContentPermissionsProgress) -> Unit = {},
): BulkContentPermissionsResult {
    require(inventoryFetchConcurrency >= 1) {
        "inventoryFetchConcurrency must be >= 1 (was $inventoryFetchConcurrency)"
    }
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = selectedLocalId)) {
        return BulkContentPermissionsResult(
            traversedPrims = 0,
            skippedPrims = 0,
            updatedItems = 0,
            skippedItems = 0,
            failedItems = 0,
            cancelled = true,
        )
    }
    if (assetTypes.isEmpty()) {
        return BulkContentPermissionsResult(
            traversedPrims = 0,
            skippedPrims = 0,
            updatedItems = 0,
            skippedItems = 0,
            failedItems = 0,
        )
    }
    val selectedObj = scene.get(selectedLocalId)
        ?: return BulkContentPermissionsResult(
            traversedPrims = 0,
            skippedPrims = 0,
            updatedItems = 0,
            skippedItems = 0,
            failedItems = 0,
        )
    val targetPrims = if (includeLinkset) {
        scene.linksetMembers(selectedObj).ifEmpty { listOf(selectedObj) }
    } else {
        listOf(selectedObj)
    }
    val expectedCircuit = circuit!!
    val reqAgentId = agentId
    val reqSessionId = sessionId

    var traversedPrims = 0
    var skippedPrims = 0
    var updatedItems = 0
    var skippedItems = 0
    var failedItems = 0
    val updatedPrimLocalIds = LinkedHashSet<Long>()
    val matchingEntries = ArrayList<BulkTaskItemTarget>()

    val progressLock = Any()
    var discoveredMatchingItems = 0
    var lastDiscoveryProcessedPrims = 0

    fun emitDiscoveryProgressLocked() {
        val processed = (traversedPrims + skippedPrims)
            .coerceAtLeast(lastDiscoveryProcessedPrims)
            .coerceAtMost(targetPrims.size)
        lastDiscoveryProcessedPrims = processed
        onProgress(
            BulkContentPermissionsProgress(
                processedPrims = processed,
                totalPrims = targetPrims.size,
                processedItems = 0,
                totalMatchingItems = discoveredMatchingItems,
                updatedItems = 0,
                skippedItems = 0,
                failedItems = 0,
                fetchingInventories = true,
            ),
        )
    }

    fun isSameActiveSession(): Boolean = _state.value == ConnectionState.CONNECTED &&
        circuit === expectedCircuit &&
        reqAgentId == agentId &&
        reqSessionId == sessionId

    try {
        val primsNeedingProperties = ArrayList<ModifiableBulkPrim>()
        for (prim in targetPrims) {
            currentCoroutineContext().ensureActive()
            val objId = prim.fullId
            if (objId == null || objId == ZERO_UUID) continue
            if (!worldInteractionRlvaGate.canEditObject(localId = prim.localId, objectId = objId).isAllowed) continue
            val cached = objectPropertiesBacking[objId] ?: _objectProperties.value[objId]
            if (!hasVerifiedPrimProperties(cached)) {
                primsNeedingProperties += ModifiableBulkPrim(
                    prim = prim,
                    objectId = objId,
                )
            }
        }
        if (primsNeedingProperties.isNotEmpty()) {
            synchronized(progressLock) {
                emitDiscoveryProgressLocked()
            }
            val _ = mapBoundedParallel(
                items = primsNeedingProperties,
                maxConcurrency = inventoryFetchConcurrency,
            ) { _, candidate ->
                currentCoroutineContext().ensureActive()
                if (!isSameActiveSession()) {
                    return@mapBoundedParallel null
                }
                loadObjectPropertiesForBulkUpdate(
                    localId = candidate.prim.localId,
                    objectId = candidate.objectId,
                    timeoutMs = propertyFetchTimeoutMs,
                    isSameActiveSession = ::isSameActiveSession,
                )
            }
        }

        val modifiablePrims = ArrayList<ModifiableBulkPrim>(targetPrims.size)
        for (prim in targetPrims) {
            currentCoroutineContext().ensureActive()
            val objId = prim.fullId
            if (objId == null || objId == ZERO_UUID) {
                synchronized(progressLock) {
                    skippedPrims++
                    emitDiscoveryProgressLocked()
                }
                continue
            }
            if (!isSameActiveSession()) {
                synchronized(progressLock) {
                    skippedPrims++
                    emitDiscoveryProgressLocked()
                }
                continue
            }
            val properties = objectPropertiesBacking[objId] ?: _objectProperties.value[objId]
            if (!hasVerifiedPrimProperties(properties) ||
                !ObjectPermissionsLogic.canModifyObject(properties, selfId, _activeGroupId.value) ||
                !worldInteractionRlvaGate.canEditObject(localId = prim.localId, objectId = objId).isAllowed
            ) {
                synchronized(progressLock) {
                    skippedPrims++
                    emitDiscoveryProgressLocked()
                }
                continue
            }
            modifiablePrims += ModifiableBulkPrim(
                prim = prim,
                objectId = objId,
            )
        }

        val fetchedPrims = mapBoundedParallel(
            items = modifiablePrims,
            maxConcurrency = inventoryFetchConcurrency,
        ) { _, candidate ->
            currentCoroutineContext().ensureActive()
            val items = loadTaskInventoryForBulkUpdate(
                localId = candidate.prim.localId,
                objectId = candidate.objectId,
                timeoutMs = inventoryFetchTimeoutMs,
                onFetching = {
                    synchronized(progressLock) {
                        emitDiscoveryProgressLocked()
                    }
                },
            )
            val matchingItems = items?.filter { it.assetType in assetTypes }
            synchronized(progressLock) {
                if (matchingItems == null) {
                    skippedPrims++
                } else {
                    traversedPrims++
                    discoveredMatchingItems += matchingItems.size
                }
                emitDiscoveryProgressLocked()
            }
            candidate to matchingItems
        }

        for ((candidate, matchingItems) in fetchedPrims) {
            if (matchingItems == null) continue
            for (item in matchingItems) {
                matchingEntries += BulkTaskItemTarget(
                    prim = candidate.prim,
                    objectId = candidate.objectId,
                    item = item,
                )
            }
        }

        val totalMatching = matchingEntries.size
        var emittedRlvaNotice = false

        fun emitMutationProgress(processedItems: Int) {
            onProgress(
                BulkContentPermissionsProgress(
                    processedPrims = targetPrims.size,
                    totalPrims = targetPrims.size,
                    processedItems = processedItems,
                    totalMatchingItems = totalMatching,
                    updatedItems = updatedItems,
                    skippedItems = skippedItems,
                    failedItems = failedItems,
                    fetchingInventories = false,
                ),
            )
        }

        fun checkRlvaEditAllowed(localId: Long, objectId: UUID): Boolean = if (!emittedRlvaNotice) {
            val allowed = worldInteractionRlvaGate.requireRlvaEditAllowed(
                localId = localId,
                objectId = objectId,
            )
            if (!allowed) {
                emittedRlvaNotice = true
            }
            allowed
        } else {
            worldInteractionRlvaGate.canEditObject(
                localId = localId,
                objectId = objectId,
            ).isAllowed
        }

        emitMutationProgress(processedItems = 0)

        for ((index, entry) in matchingEntries.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (!isSameActiveSession()) {
                failedItems += totalMatching - index
                emitMutationProgress(processedItems = totalMatching)
                break
            }

            if (!checkRlvaEditAllowed(localId = entry.prim.localId, objectId = entry.objectId)) {
                skippedItems++
                emitMutationProgress(processedItems = index + 1)
                continue
            }

            val currentItem = TaskPermissionUpdatePolicy.currentItem(
                actualObjectId = scene.get(entry.prim.localId)?.fullId,
                expectedObjectId = entry.objectId,
                inventoryState = taskInventoryStates.value[entry.objectId],
                requestedItem = entry.item,
            )
            if (currentItem == null) {
                skippedItems++
                emitMutationProgress(processedItems = index + 1)
                continue
            }

            val properties = objectPropertiesBacking[entry.objectId] ?: _objectProperties.value[entry.objectId]
            if (!TaskPermissionUpdatePolicy.canEdit(properties, currentItem, selfId, _activeGroupId.value)) {
                skippedItems++
                emitMutationProgress(processedItems = index + 1)
                continue
            }

            val allowedMask = currentItem.ownerMask and currentItem.baseMask
            val desiredMct = desiredNextOwnerMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS
            val effectiveDesiredMct = if (
                currentItem.assetType == ObjectPermissionsLogic.ASSET_TYPE_SETTINGS &&
                (allowedMask and ObjectPermissionsLogic.PERM_COPY) != 0L
            ) {
                desiredMct or ObjectPermissionsLogic.PERM_COPY
            } else {
                desiredMct
            }
            val requestedNextOwnerMask =
                (currentItem.nextOwnerMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS.inv()) or
                    effectiveDesiredMct
            val sanitizedNextOwner = TaskPermissionUpdatePolicy.exactNextOwnerMask(
                item = currentItem,
                requestedMask = requestedNextOwnerMask,
            )
            if (sanitizedNextOwner == null) {
                skippedItems++
                emitMutationProgress(processedItems = index + 1)
                continue
            }

            val sanitizedGroup = ObjectPermissionsLogic.sanitizeTaskItemGroupMask(
                ownerMask = allowedMask,
                shareWithGroup = shareWithGroup,
            )
            val sanitizedEveryone = ObjectPermissionsLogic.sanitizeTaskItemEveryoneMask(
                ownerMask = allowedMask,
                allowCopy = allowEveryoneCopy,
            )

            if (sanitizedNextOwner == currentItem.nextOwnerMask &&
                sanitizedGroup == currentItem.groupMask &&
                sanitizedEveryone == currentItem.everyoneMask
            ) {
                skippedItems++
                emitMutationProgress(processedItems = index + 1)
                continue
            }

            val packet = Messages.updateTaskInventory(
                agentId = reqAgentId,
                sessionId = reqSessionId,
                localId = entry.prim.localId,
                item = currentItem,
                nextOwnerMask = sanitizedNextOwner,
                groupMask = sanitizedGroup,
                everyoneMask = sanitizedEveryone,
            )

            if (!isSameActiveSession()) {
                failedItems += totalMatching - index
                emitMutationProgress(processedItems = totalMatching)
                break
            }
            val stillCurrent = TaskPermissionUpdatePolicy.currentItem(
                actualObjectId = scene.get(entry.prim.localId)?.fullId,
                expectedObjectId = entry.objectId,
                inventoryState = taskInventoryStates.value[entry.objectId],
                requestedItem = currentItem,
            ) != null
            if (!stillCurrent || !checkRlvaEditAllowed(localId = entry.prim.localId, objectId = entry.objectId)) {
                skippedItems++
                emitMutationProgress(processedItems = index + 1)
                continue
            }

            expectedCircuit.send(packet)
            // Circuit.send() only enqueues; flush so the packet is transmitted
            // before it is counted/reported (a progress-triggered logout could
            // otherwise close the circuit and discard the queued packet).
            expectedCircuit.flushPendingSends()
            updatedItems++
            val _ = updatedPrimLocalIds.add(entry.prim.localId)
            emitMutationProgress(processedItems = index + 1)

            if (packetDelayMs > 0L && index + 1 < totalMatching) {
                delay(packetDelayMs)
            }
        }

        return BulkContentPermissionsResult(
            traversedPrims = traversedPrims,
            skippedPrims = skippedPrims,
            updatedItems = updatedItems,
            skippedItems = skippedItems,
            failedItems = failedItems,
            cancelled = false,
        )
    } finally {
        if (updatedPrimLocalIds.isNotEmpty() && isSameActiveSession()) {
            for (localId in updatedPrimLocalIds) {
                scheduleTaskInventoryRefresh(
                    localId = localId,
                    expectedCircuit = expectedCircuit,
                    reqAgentId = reqAgentId,
                    reqSessionId = reqSessionId,
                )
            }
            system(
                SystemChatReason.UpdatedBulkContentPermissions(
                    itemCount = updatedItems,
                    primCount = updatedPrimLocalIds.size,
                ),
            )
        }
    }
}

private suspend fun ViewerSession.loadObjectPropertiesForBulkUpdate(
    localId: Long,
    objectId: UUID,
    timeoutMs: Long,
    isSameActiveSession: () -> Boolean,
): ObjectInspectInfo? {
    val cached = objectPropertiesBacking[objectId] ?: _objectProperties.value[objectId]
    if (hasVerifiedPrimProperties(cached)) {
        return cached
    }
    if (!isSameActiveSession()) {
        return null
    }
    requestObjectPropertiesImpl(localId = localId, fullId = objectId, force = true)
    return withTimeoutOrNull(timeoutMs) {
        val _ = merge(_objectProperties, _state).first {
            !isSameActiveSession() ||
                hasVerifiedPrimProperties(objectPropertiesBacking[objectId] ?: _objectProperties.value[objectId])
        }
        if (!isSameActiveSession()) {
            null
        } else {
            (objectPropertiesBacking[objectId] ?: _objectProperties.value[objectId])
                ?.takeIf { hasVerifiedPrimProperties(it) }
        }
    }
}

private suspend fun ViewerSession.loadTaskInventoryForBulkUpdate(
    localId: Long,
    objectId: UUID,
    timeoutMs: Long,
    onFetching: () -> Unit,
): List<TaskInventoryItem>? {
    val existingState = _taskInventoryStates.value[objectId]
    if (existingState is TaskInventoryLoadState.Loaded) {
        return existingState.items
    }
    if (existingState !is TaskInventoryLoadState.Failed) {
        val cached = taskInventoriesBacking[objectId] ?: _taskInventories.value[objectId]
        if (cached != null) {
            return cached
        }
    }
    if (_state.value != ConnectionState.CONNECTED) {
        return null
    }
    onFetching()
    if (existingState !is TaskInventoryLoadState.Loading) {
        requestTaskInventoryImpl(localId)
    }
    val terminal = withTimeoutOrNull(timeoutMs) {
        taskInventoryStates.first { map ->
            val s = map[objectId]
            s is TaskInventoryLoadState.Loaded || s is TaskInventoryLoadState.Failed
        }[objectId]
    }
    return (terminal as? TaskInventoryLoadState.Loaded)?.items
}

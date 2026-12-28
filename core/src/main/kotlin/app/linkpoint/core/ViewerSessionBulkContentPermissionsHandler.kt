package app.linkpoint.core

import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal const val BULK_TASK_INVENTORY_PACKET_DELAY_MS: Long = 50L
internal const val BULK_TASK_INVENTORY_FETCH_TIMEOUT_MS: Long = 10_000L

private data class ModifiableBulkPrim(
    val prim: SimObject,
    val objectId: UUID,
    val properties: ObjectInspectInfo?,
)

private data class BulkTaskItemTarget(
    val prim: SimObject,
    val properties: ObjectInspectInfo?,
    val item: TaskInventoryItem,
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

    try {
        val modifiablePrims = ArrayList<ModifiableBulkPrim>(targetPrims.size)
        for (prim in targetPrims) {
            currentCoroutineContext().ensureActive()
            val objId = prim.fullId
            if (objId == null) {
                synchronized(progressLock) {
                    skippedPrims++
                    emitDiscoveryProgressLocked()
                }
                continue
            }
            val properties = objectPropertiesBacking[objId] ?: _objectProperties.value[objId]
            if (!ObjectPermissionsLogic.canModifyObject(properties, selfId, _activeGroupId.value)) {
                synchronized(progressLock) {
                    skippedPrims++
                    emitDiscoveryProgressLocked()
                }
                continue
            }
            modifiablePrims += ModifiableBulkPrim(
                prim = prim,
                objectId = objId,
                properties = properties,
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
                    properties = candidate.properties,
                    item = item,
                )
            }
        }

        val totalMatching = matchingEntries.size
        onProgress(
            BulkContentPermissionsProgress(
                processedPrims = targetPrims.size,
                totalPrims = targetPrims.size,
                processedItems = 0,
                totalMatchingItems = totalMatching,
                updatedItems = 0,
                skippedItems = 0,
                failedItems = 0,
                fetchingInventories = false,
            ),
        )

        for ((index, entry) in matchingEntries.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (_state.value != ConnectionState.CONNECTED || circuit !== expectedCircuit) {
                failedItems += totalMatching - index
                onProgress(
                    BulkContentPermissionsProgress(
                        processedPrims = targetPrims.size,
                        totalPrims = targetPrims.size,
                        processedItems = totalMatching,
                        totalMatchingItems = totalMatching,
                        updatedItems = updatedItems,
                        skippedItems = skippedItems,
                        failedItems = failedItems,
                        fetchingInventories = false,
                    ),
                )
                break
            }

            if (!ObjectPermissionsLogic.canModifyTaskItem(entry.properties, entry.item, selfId, _activeGroupId.value)) {
                skippedItems++
                onProgress(
                    BulkContentPermissionsProgress(
                        processedPrims = targetPrims.size,
                        totalPrims = targetPrims.size,
                        processedItems = index + 1,
                        totalMatchingItems = totalMatching,
                        updatedItems = updatedItems,
                        skippedItems = skippedItems,
                        failedItems = failedItems,
                        fetchingInventories = false,
                    ),
                )
                continue
            }

            val sanitizedNextOwner = ObjectPermissionsLogic.sanitizeNextOwnerMask(
                ownerMask = entry.item.ownerMask,
                desiredNextOwnerMask = desiredNextOwnerMask,
                assetType = entry.item.assetType,
            )
            val sanitizedGroup = ObjectPermissionsLogic.sanitizeTaskItemGroupMask(
                ownerMask = entry.item.ownerMask,
                shareWithGroup = shareWithGroup,
            )
            val sanitizedEveryone = ObjectPermissionsLogic.sanitizeTaskItemEveryoneMask(
                ownerMask = entry.item.ownerMask,
                allowCopy = allowEveryoneCopy,
            )

            if (sanitizedNextOwner == entry.item.nextOwnerMask &&
                sanitizedGroup == entry.item.groupMask &&
                sanitizedEveryone == entry.item.everyoneMask
            ) {
                skippedItems++
                onProgress(
                    BulkContentPermissionsProgress(
                        processedPrims = targetPrims.size,
                        totalPrims = targetPrims.size,
                        processedItems = index + 1,
                        totalMatchingItems = totalMatching,
                        updatedItems = updatedItems,
                        skippedItems = skippedItems,
                        failedItems = failedItems,
                        fetchingInventories = false,
                    ),
                )
                continue
            }

            expectedCircuit.send(
                Messages.updateTaskInventory(
                    agentId = reqAgentId,
                    sessionId = reqSessionId,
                    localId = entry.prim.localId,
                    item = entry.item,
                    nextOwnerMask = sanitizedNextOwner,
                    groupMask = sanitizedGroup,
                    everyoneMask = sanitizedEveryone,
                ),
            )
            updatedItems++
            val _ = updatedPrimLocalIds.add(entry.prim.localId)
            onProgress(
                BulkContentPermissionsProgress(
                    processedPrims = targetPrims.size,
                    totalPrims = targetPrims.size,
                    processedItems = index + 1,
                    totalMatchingItems = totalMatching,
                    updatedItems = updatedItems,
                    skippedItems = skippedItems,
                    failedItems = failedItems,
                    fetchingInventories = false,
                ),
            )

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
        if (updatedPrimLocalIds.isNotEmpty() &&
            _state.value == ConnectionState.CONNECTED &&
            circuit === expectedCircuit
        ) {
            for (localId in updatedPrimLocalIds) {
                scheduleTaskInventoryRefresh(
                    localId = localId,
                    expectedCircuit = expectedCircuit,
                    reqAgentId = reqAgentId,
                    reqSessionId = reqSessionId,
                )
            }
            system("Updated content permissions for $updatedItems item(s) across ${updatedPrimLocalIds.size} prim(s)")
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

package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession.TaskInventoryTransferFence
import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Progress state for the Inventory boxed-object and in-world Quick Unpacker flows. */
sealed class UnpackProgressState {
    data object Idle : UnpackProgressState()
    data class Working(
        val itemName: String,
        val stepLabel: UiText,
        val moveConfirmation: BulkUnpackMoveConfirmation? = null,
    ) : UnpackProgressState()
    data class Done(
        val itemName: String,
        val summary: UiText,
        val destFolderId: UUID? = null,
        val unpackedItemCount: Int = 0,
        val sourceBoxItemId: UUID? = null,
        val movedItemCount: Int = 0,
        val skippedItemCount: Int = 0,
    ) : UnpackProgressState()
    data class Unconfirmed(
        val itemName: String,
        val reason: UiText,
        val boxLocalId: Long,
        val hasNoCopyContents: Boolean = false,
        val recoveryFence: TaskInventoryTransferFence? = null,
    ) : UnpackProgressState()
    data class Error(val itemName: String, val reason: UiText) : UnpackProgressState()
}

/** One-shot decision for one loaded batch; never persisted or reused by a later unpack. */
class BulkUnpackMoveConfirmation internal constructor(val itemCount: Int) {
    private val decision = CompletableDeferred<Boolean>()

    fun respond(approved: Boolean) {
        val _ = decision.complete(approved)
    }

    internal suspend fun awaitApproval(): Boolean = try {
        withTimeoutOrNull(60_000L) { decision.await() } == true
    } finally {
        decision.cancel()
    }
}

/** Typed outcome for copying or moving a single item from an in-world object's task inventory into Inventory. */
sealed class TaskItemCopyResult {
    data class Verified(
        val itemName: String,
        val destFolderId: UUID,
        val wasMoved: Boolean = false,
    ) : TaskItemCopyResult()
    data class Unconfirmed(val itemName: String, val reason: UiText) : TaskItemCopyResult()
    data class PermissionDenied(val itemName: String, val reason: UiText) : TaskItemCopyResult()
    data class Error(val itemName: String, val reason: UiText) : TaskItemCopyResult()
}

data class BoxUnpackSceneContext(val agentId: UUID, val sessionId: UUID, val regionHandle: Long)

/**
 * Narrow session boundary used by [BoxUnpackCoordinator].
 * Automated cleanup only requests a take into Inventory for an exact same-session, same-region
 * object. It never deletes a resident's box on the strength of cached inventory or a local ID.
 */
interface BoxUnpackGateway {
    fun isConnected(): Boolean
    fun selfId(): UUID?
    fun activeGroupId(): UUID? = null
    fun sceneSnapshot(): List<SimObject>
    fun objectProperties(): Map<UUID, ObjectPropertiesInfo>
    fun taskInventoryStates(): Map<UUID, TaskInventoryLoadState>
    fun taskInventories(): Map<UUID, List<TaskInventoryItem>>
    val inventoryDeliveries: SharedFlow<InventoryDeliveryEvent>
    fun folderItemIds(folderId: UUID): Set<UUID>
    fun resolveInventoryItem(item: InventoryItem): InventoryItem = item
    fun isWritableUnpackParent(item: InventoryItem): Boolean = true
    fun receivedItemsOrObjectsFolderId(): UUID
    fun objectsFolderId(): UUID? = null
    fun canRez(): Boolean = true
    fun canOpenInventory(): Boolean = true
    fun canEditObject(localId: Long, objectId: UUID? = null): Boolean = true
    fun rezInventoryItem(item: InventoryItem): Vec3
    fun inspectObject(localId: Long)
    fun requestTaskInventory(localId: Long)
    suspend fun createInventoryFolderAsync(parentId: UUID, name: String): UUID
    suspend fun removeInventoryFolderAsync(folderId: UUID)
    fun captureTaskInventoryTransferFence(localId: Long, objectId: UUID): TaskInventoryTransferFence?
    fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID)
    suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean = false)
    fun sceneContext(): BoxUnpackSceneContext?
    fun takeObjectIfCurrent(localId: Long, fullId: UUID, context: BoxUnpackSceneContext): Boolean
    suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult
    suspend fun tryOnFolderOutfitItemsResult(folderId: UUID, demoName: String): OutfitActionResult = wearFolderOutfitItemsResult(folderId)
}

data class BoxUnpackTiming(
    val rezPollAttempts: Int = 16,
    val rezPollDelayMs: Long = 300L,
    val taskInventoryPollAttempts: Int = 20,
    val taskInventoryPollDelayMs: Long = 350L,
    val copyItemDelayMs: Long = 60L,
    val verifyPollIntervalMs: Long = 500L,
    val verifyIdleTimeoutMs: Long = 4_000L,
    val verifyMaxTimeoutMs: Long = 30_000L,
    val returnDeliveryTimeoutMs: Long = 2_000L,
    val returnPollIntervalMs: Long = 400L,
    val returnMaxTimeoutMs: Long = 3_500L,
)

data class BoxUnpackMessages(
    val folderCreateFailed: (boxName: String) -> UiText = { boxName ->
        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_COPY_FOLDER_CREATE_FAILED), boxName)
    },
    val folderRefreshFailed: (boxName: String) -> UiText = { boxName ->
        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_COPY_FOLDER_REFRESH_FAILED), boxName)
    },
    val wearFailed: (boxName: String) -> UiText = { boxName ->
        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_COPY_WEAR_FAILED), boxName)
    },
    val unpackedItemFallback: () -> String = { "Unpacked Item" },
    val unpackedObjectFallback: () -> String = { "Unpacked Object" },
    val itemFallback: () -> String = { "Item" },
)

/**
 * Serialized coordinator for both inventory-box unpacking (`unpackBoxItem`) and already-rezzed
 * in-world object unpacking (`unpackRezzedObject`).
 *
 * Guarantees single-flight execution, explicit folder-creation error handling without parent
 * fallback, full expected-count delivery verification strictly in the destination folder, and
 * non-destructive recovery via `takeObject` (never destructive deletion).
 */
class BoxUnpackCoordinator(
    private val scope: CoroutineScope,
    private val gateway: BoxUnpackGateway,
    private val messages: BoxUnpackMessages = BoxUnpackMessages(),
    private val timing: BoxUnpackTiming = BoxUnpackTiming(),
    private val onUnpackSucceeded: () -> Unit = {},
) {
    private val _unpackProgress = MutableStateFlow<UnpackProgressState>(UnpackProgressState.Idle)
    val unpackProgress: StateFlow<UnpackProgressState> = _unpackProgress.asStateFlow()

    private val activeJobLock = Any()
    private var activeJob: Job? = null

    fun isBusy(): Boolean = synchronized(activeJobLock) { activeJob?.isActive == true }

    fun dismiss() {
        synchronized(activeJobLock) {
            if (activeJob?.isActive == true) return
        }
        _unpackProgress.value = UnpackProgressState.Idle
    }

    /** Consume only the displayed recovery card, and never act on an expired simulator handle. */
    fun recoverUnconfirmed(expected: UnpackProgressState.Unconfirmed, action: (Long) -> Unit) {
        if (_unpackProgress.value !== expected || isBusy()) return
        val fence = expected.recoveryFence
        if (fence?.isCurrent() != true) {
            val _ = _unpackProgress.compareAndSet(
                expected,
                UnpackProgressState.Error(expected.itemName, UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_DELIVERY_UNVERIFIED), expected.itemName)),
            )
            return
        }
        if (!_unpackProgress.compareAndSet(expected, UnpackProgressState.Idle)) return
        // Recheck immediately before handing off to the existing target validation.
        if (fence.isCurrent()) action(expected.boxLocalId)
    }

    fun reset() {
        val jobToCancel = synchronized(activeJobLock) {
            val current = activeJob
            activeJob = null
            current
        }
        jobToCancel?.cancel()
        _unpackProgress.value = UnpackProgressState.Idle
    }

    /**
     * Unpacks a boxed Inventory object (`assetType == 6`) by rezzing it briefly in front of the
     * avatar, matching only a newly rezzed object owned by the resident, fetching its task
     * inventory, copying all contents into a newly created matching folder, verifying full
     * delivery in that folder, and returning the box to Inventory via `takeObject`.
     */
    fun unpackBoxItem(
        item: InventoryItem,
        alsoTryOn: Boolean = false,
    ) {
        val boxName = item.name.ifBlank { messages.unpackedItemFallback() }
        launchSingleFlight(
            itemName = boxName,
            initialStepLabel = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_REZZING_BOX)),
            requireCanRez = true,
        ) {
            runInventoryBoxUnpack(item, boxName, alsoTryOn)
        }
    }

    /**
     * Non-destructive in-world unpack helper for already-rezzed boxes (`WorldActionSheet` and
     * `BuildStudioSheet`). Copies all contents into a newly created matching Inventory folder,
     * verifies delivery in that folder, and leaves the rezzed box intact in-world.
     */
    fun unpackRezzedObject(
        obj: SimObject,
        displayName: String? = null,
        alsoWear: Boolean = false,
        tryOn: Boolean = false,
    ) {
        val objId = obj.fullId
            ?: gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId }?.fullId
        val boxName = displayName?.takeIf { it.isNotBlank() }
            ?: objId?.let { gateway.objectProperties()[it]?.name }?.takeIf { it.isNotBlank() }
            ?: messages.unpackedObjectFallback()
        launchSingleFlight(
            itemName = boxName,
            initialStepLabel = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_READING_NAMED_BOX_CONTENTS), boxName),
            targetLocalId = obj.localId,
            targetObjectId = objId,
        ) {
            runRezzedObjectUnpack(obj, boxName, alsoWear = alsoWear || tryOn, tryOn = tryOn)
        }
    }

    /**
     * Copies a single item from an in-world object's task inventory into [destFolderId],
     * validating resident ownership and copy eligibility before dispatching `MoveTaskInventory`
     * and reusing [copyAndVerifyDelivery] to confirm arrival in Inventory.
     */
    suspend fun copySingleTaskItem(
        obj: SimObject,
        item: TaskInventoryItem,
        destFolderId: UUID,
    ): TaskItemCopyResult {
        check(gateway.isConnected()) { "Not connected to simulator" }
        val itemName = item.name.ifBlank { messages.itemFallback() }
        val objId = obj.fullId
            ?: gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId }?.fullId
        if (!gateway.canOpenInventory()) {
            return TaskItemCopyResult.PermissionDenied(
                itemName = itemName,
                reason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)),
            )
        }
        if (!gateway.canEditObject(localId = obj.localId, objectId = objId)) {
            return TaskItemCopyResult.PermissionDenied(
                itemName = itemName,
                reason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED)),
            )
        }
        val objectProperties = objId?.let { gateway.objectProperties()[it] }
        val eligibility = ObjectPermissionsLogic.evaluateTaskItemCopyEligibility(
            objectProperties = objectProperties,
            objectOwnerId = obj.ownerId,
            item = item,
            agentId = gateway.selfId(),
            activeGroupId = gateway.activeGroupId(),
        )
        when (eligibility) {
            ObjectPermissionsLogic.TaskItemCopyEligibility.NOT_OWNER -> {
                return TaskItemCopyResult.PermissionDenied(
                    itemName = itemName,
                    reason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_NO_PERMISSION), itemName),
                )
            }

            ObjectPermissionsLogic.TaskItemCopyEligibility.NO_COPY_PERMISSION -> {
                return TaskItemCopyResult.PermissionDenied(
                    itemName = itemName,
                    reason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_NO_COPY_PERMISSION), itemName),
                )
            }

            ObjectPermissionsLogic.TaskItemCopyEligibility.ELIGIBLE,
            ObjectPermissionsLogic.TaskItemCopyEligibility.ELIGIBLE_MOVE,
            -> Unit
        }

        val verification = copyAndVerifyDelivery(
            boxLocalId = obj.localId,
            destFolderId = destFolderId,
            contents = listOf(item),
            onProgress = null,
        )
        return when {
            verification.verifiedCount >= 1 -> {
                val wasMoved = eligibility == ObjectPermissionsLogic.TaskItemCopyEligibility.ELIGIBLE_MOVE
                if (wasMoved) {
                    gateway.requestTaskInventory(obj.localId)
                }
                TaskItemCopyResult.Verified(
                    itemName = itemName,
                    destFolderId = destFolderId,
                    wasMoved = wasMoved,
                )
            }

            verification.fetchFailed -> {
                TaskItemCopyResult.Error(
                    itemName = itemName,
                    reason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_DELIVERY_UNVERIFIED), itemName),
                )
            }

            else -> {
                TaskItemCopyResult.Unconfirmed(
                    itemName = itemName,
                    reason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_NOT_ARRIVED_TIMEOUT), itemName),
                )
            }
        }
    }

    private fun launchSingleFlight(
        itemName: String,
        initialStepLabel: UiText,
        requireCanRez: Boolean = false,
        targetLocalId: Long = 0L,
        targetObjectId: UUID? = null,
        block: suspend () -> Unit,
    ) {
        val jobToStart: Job = synchronized(activeJobLock) {
            if (activeJob?.isActive == true) {
                return
            }
            if (!gateway.isConnected()) {
                _unpackProgress.value = UnpackProgressState.Error(
                    itemName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_NOT_CONNECTED)),
                )
                return
            }
            if (!gateway.canOpenInventory()) {
                _unpackProgress.value = UnpackProgressState.Error(
                    itemName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)),
                )
                return
            }
            if (requireCanRez && !gateway.canRez()) {
                _unpackProgress.value = UnpackProgressState.Error(
                    itemName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_REZ_RESTRICTED)),
                )
                return
            }
            if (!gateway.canEditObject(localId = targetLocalId, objectId = targetObjectId)) {
                _unpackProgress.value = UnpackProgressState.Error(
                    itemName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED)),
                )
                return
            }
            _unpackProgress.value = UnpackProgressState.Working(itemName, initialStepLabel)
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _unpackProgress.value = UnpackProgressState.Error(
                        itemName,
                        e.message?.takeIf { it.isNotBlank() }?.let { UiText.DynamicString(it) }
                            ?: UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_ACTION_ERROR_REQUEST_FAILED)),
                    )
                } finally {
                    synchronized(activeJobLock) {
                        if (activeJob === coroutineContext[Job]) {
                            activeJob = null
                        }
                    }
                }
            }
            activeJob = job
            job
        }
        val _ = jobToStart.start()
    }

    private suspend fun runInventoryBoxUnpack(
        item: InventoryItem,
        boxName: String,
        alsoTryOn: Boolean = false,
    ) {
        val initialResolvedItem = gateway.resolveInventoryItem(item)
        val isNoCopySourceBox = initialResolvedItem.assetType != AT_LINK && !initialResolvedItem.canOwnerCopy
        val rezContext = gateway.sceneContext()
        if (rezContext == null) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_NOT_CONNECTED)),
            )
            return
        }
        val beforeLocalIds = gateway.sceneSnapshot().map { it.localId }.toSet()
        val selfId = gateway.selfId()
        val rezTarget = gateway.rezInventoryItem(item)

        var rezzedObj: SimObject? = null
        var boxCleanedUp = false
        var moveBatchPlanned = false
        var moveFenceForCleanup: TaskInventoryTransferFence? = null
        var targetReadFence: TaskInventoryTransferFence? = null
        var moveDispatchMayHaveStarted = false
        val inspectedLocalIds = HashSet<Long>()

        fun findRezzedBoxCandidate(inspectCandidates: Boolean = false): SimObject? {
            if (gateway.sceneContext() != rezContext) return null
            val candidates = gateway.sceneSnapshot().filter { obj ->
                obj.localId !in beforeLocalIds && !obj.isAvatar && obj.parentId == 0L
            }
            if (inspectCandidates && selfId != null) {
                val props = gateway.objectProperties()
                for (obj in candidates) {
                    val ownerMatchesOrUnknown = obj.ownerId == null || obj.ownerId == selfId
                    val needsProps = obj.fullId == null || !props.containsKey(obj.fullId)
                    if (ownerMatchesOrUnknown && needsProps && inspectedLocalIds.add(obj.localId)) {
                        val _ = runCatching { gateway.inspectObject(obj.localId) }
                    }
                }
            }
            return selectRezzedBoxCandidate(
                candidates = candidates,
                selfId = selfId,
                boxName = boxName,
                objectProperties = gateway.objectProperties(),
                rezTarget = rezTarget,
            )
        }

        suspend fun refreshNoCopySourceFolder() {
            try {
                val resolvedItem = gateway.resolveInventoryItem(item)
                if (resolvedItem.assetType != AT_LINK && !resolvedItem.canOwnerCopy && resolvedItem.parentId != ZERO_UUID) {
                    gateway.fetchInventoryFolder(resolvedItem.parentId, force = true)
                }
            } catch (err: CancellationException) {
                throw err
            } catch (_: Exception) {
                // Best-effort refresh; still surface the rez failure to the resident.
            }
        }

        fun cleanupRezzedBox(target: SimObject): Boolean {
            if (boxCleanedUp) return false
            boxCleanedUp = true
            val fullId = target.fullId ?: return false
            if (gateway.sceneContext() != rezContext || fullId == ZERO_UUID) return false
            val current = gateway.sceneSnapshot().firstOrNull { it.localId == target.localId } ?: return false
            if (current.fullId != fullId || current.parentId != 0L || current.isAvatar) return false
            val owner = current.ownerId ?: gateway.objectProperties()[fullId]?.ownerId
            if (owner != rezContext.agentId) return false
            // The gateway rechecks the live circuit, scene identity and owner immediately before sending.
            return runCatching { gateway.takeObjectIfCurrent(target.localId, fullId, rezContext) }.getOrDefault(false)
        }

        try {
            for (attempt in 0 until timing.rezPollAttempts) {
                delay(timing.rezPollDelayMs)
                val matched = findRezzedBoxCandidate(inspectCandidates = true)
                if (matched != null) {
                    rezzedObj = matched
                    break
                }
            }

            val targetObj = rezzedObj
            if (targetObj == null) {
                refreshNoCopySourceFolder()
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_BOX_DID_NOT_REZ)),
                )
                return
            }

            _unpackProgress.value = UnpackProgressState.Working(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_READING_BOX_CONTENTS)),
            )
            targetReadFence = targetObj.fullId?.let { gateway.captureTaskInventoryTransferFence(targetObj.localId, it) }
            gateway.inspectObject(targetObj.localId)
            val loadResult = loadTaskInventory(targetObj, reuseCached = false)
            if (targetReadFence?.isCurrent() == false) {
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_DELIVERY_UNVERIFIED), boxName),
                )
                return
            }
            if (loadResult.failureReason != null) {
                val requestedReturn = cleanupRezzedBox(targetObj)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    if (requestedReturn) {
                        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_FAILED_RETURNED), loadResult.failureReason)
                    } else {
                        UiText.DynamicString(loadResult.failureReason)
                    },
                )
                return
            }

            val resolvedContents = loadResult.items
            if (resolvedContents == null) {
                val requestedReturn = cleanupRezzedBox(targetObj)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(
                        ViewerHostBridge.stringRes(
                            if (requestedReturn) ViewerHostStringKey.UNPACK_TIMEOUT_READING_RETURNED else ViewerHostStringKey.UNPACK_TIMEOUT_READING,
                        ),
                        boxName,
                    ),
                )
                return
            }

            if (resolvedContents.isEmpty()) {
                val requestedReturn = cleanupRezzedBox(targetObj)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(
                        ViewerHostBridge.stringRes(
                            if (requestedReturn) ViewerHostStringKey.UNPACK_NO_COPYABLE_RETURNED else ViewerHostStringKey.UNPACK_NO_COPYABLE,
                        ),
                        boxName,
                    ),
                )
                return
            }

            val latestObj = gateway.sceneSnapshot().firstOrNull {
                it.localId == targetObj.localId && (targetObj.fullId == null || it.fullId == targetObj.fullId)
            }
            val resolvedObj = latestObj ?: targetObj
            val resolvedFullId = resolvedObj.fullId ?: targetObj.fullId
            val resolvedProps = resolvedFullId?.let { gateway.objectProperties()[it] }
            val eligibility = ObjectPermissionsLogic.evaluateBulkUnpackEligibility(
                objectProperties = resolvedProps,
                objectOwnerId = resolvedObj.ownerId ?: targetObj.ownerId,
                items = resolvedContents,
                agentId = gateway.selfId(),
                activeGroupId = gateway.activeGroupId(),
            )
            if (!eligibility.hasEligibleItems) {
                val requestedReturn = cleanupRezzedBox(targetObj)
                val reason = if (eligibility.skippedNotOwnerCount > 0 && eligibility.skippedNoCopyCount == 0) {
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_NOT_OWNER), boxName)
                } else {
                    UiText.StringResource(
                        ViewerHostBridge.stringRes(
                            if (requestedReturn) ViewerHostStringKey.UNPACK_NO_COPYABLE_RETURNED else ViewerHostStringKey.UNPACK_NO_COPYABLE,
                        ),
                        boxName,
                    )
                }
                _unpackProgress.value = UnpackProgressState.Error(boxName, reason)
                return
            }

            if (!gateway.canOpenInventory()) {
                val _ = cleanupRezzedBox(targetObj)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)),
                )
                return
            }
            if (!gateway.canEditObject(localId = targetObj.localId, objectId = resolvedFullId)) {
                val _ = cleanupRezzedBox(targetObj)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED)),
                )
                return
            }
            val eligibleContents = eligibility.eligibleItems
            val expectedCount = eligibleContents.size
            val movedItemCount = eligibility.movableCount
            val skippedItemCount = eligibility.skippedNotOwnerCount + eligibility.skippedNoCopyCount
            val recoveryFence = targetReadFence
            val moveFence = recoveryFence.takeIf { movedItemCount > 0 }
            moveBatchPlanned = movedItemCount > 0
            moveFenceForCleanup = moveFence
            if (!approveBulkMove(boxName, movedItemCount, resolvedObj, resolvedContents, resolvedProps, moveFence)) {
                if (moveFence?.isCurrent() == true) {
                    val _ = cleanupRezzedBox(targetObj)
                }
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_MOVE_CONFIRM_CANCELLED)),
                )
                return
            }
            _unpackProgress.value = UnpackProgressState.Working(
                boxName,
                UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_CREATING_FOLDER_AND_COPYING), expectedCount, expectedCount),
            )
            val parentId = if (gateway.isWritableUnpackParent(item)) {
                item.parentId
            } else {
                gateway.receivedItemsOrObjectsFolderId()
            }
            val destFolderId = try {
                gateway.createInventoryFolderAsync(parentId, boxName)
            } catch (err: CancellationException) {
                throw err
            } catch (_: Exception) {
                val canReturnBox = moveFence == null || moveFence.isCurrent()
                val requestedReturn = canReturnBox && cleanupRezzedBox(targetObj)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    if (requestedReturn) {
                        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_FAILED_RETURNED), messages.folderCreateFailed(boxName))
                    } else {
                        messages.folderCreateFailed(boxName)
                    },
                )
                return
            }

            moveDispatchMayHaveStarted = moveBatchPlanned
            val verification = copyAndVerifyDelivery(
                boxLocalId = targetObj.localId,
                destFolderId = destFolderId,
                contents = eligibleContents,
                moveFence = moveFence,
                approvedObject = resolvedObj.takeIf { moveFence != null },
                approvedProperties = resolvedProps,
                onProgress = { verified, expected ->
                    _unpackProgress.value = UnpackProgressState.Working(
                        boxName,
                        if (verified > 0) {
                            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_VERIFYING_PROGRESS), verified, expected)
                        } else {
                            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_VERIFYING_INVENTORY))
                        },
                    )
                },
            )

            if (moveFence?.isCurrent() == false) {
                // Do not publish an actionable local-ID-only recovery card for another simulator.
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_DELIVERY_UNVERIFIED), boxName),
                )
                return
            }

            if (verification.verifiedCount >= expectedCount) {
                _unpackProgress.value = UnpackProgressState.Working(
                    boxName,
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_RETURNING_BOX)),
                )
                val boxReturnedToInventory: Boolean
                val resolvedSourceBoxItemId: UUID?
                if (isNoCopySourceBox) {
                    var requestedReturn = false
                    resolvedSourceBoxItemId = takeNoCopyBoxAndCaptureReturnedId(
                        boxName = boxName,
                        takeBox = { cleanupRezzedBox(targetObj).also { requestedReturn = it } },
                    )
                    boxReturnedToInventory = requestedReturn
                } else {
                    boxReturnedToInventory = cleanupRezzedBox(targetObj)
                    resolvedSourceBoxItemId = item.id
                }
                if (alsoTryOn) {
                    val tryOnResult = try {
                        gateway.tryOnFolderOutfitItemsResult(destFolderId, boxName)
                    } catch (err: CancellationException) {
                        throw err
                    } catch (_: Exception) {
                        _unpackProgress.value = UnpackProgressState.Error(
                            boxName,
                            messages.wearFailed(boxName),
                        )
                        return
                    }
                    when (tryOnResult) {
                        is OutfitActionResult.Success -> {
                            val worn = tryOnResult.itemCount
                            _unpackProgress.value = UnpackProgressState.Done(
                                itemName = boxName,
                                summary = formatUnpackDoneSummary(
                                    verifiedCount = verification.verifiedCount,
                                    movedCount = movedItemCount,
                                    skippedCount = skippedItemCount,
                                    boxName = boxName,
                                    boxReturned = boxReturnedToInventory,
                                    wornCount = worn,
                                ),
                                destFolderId = destFolderId,
                                unpackedItemCount = verification.verifiedCount,
                                sourceBoxItemId = resolvedSourceBoxItemId,
                                movedItemCount = movedItemCount,
                                skippedItemCount = skippedItemCount,
                            )
                        }

                        is OutfitActionResult.Failed,
                        is OutfitActionResult.BlockedByRlva,
                        OutfitActionResult.NotConnected,
                        is OutfitActionResult.MandatoryBodyPart,
                        is OutfitActionResult.UnsupportedItem,
                        is OutfitActionResult.NotWorn,
                        is OutfitActionResult.AttachmentLimitReached,
                        -> {
                            _unpackProgress.value = UnpackProgressState.Error(
                                boxName,
                                UiText.DynamicString(tryOnResult.toUserMessage()),
                            )
                            return
                        }
                    }
                } else {
                    _unpackProgress.value = UnpackProgressState.Done(
                        itemName = boxName,
                        summary = formatUnpackDoneSummary(
                            verifiedCount = verification.verifiedCount,
                            movedCount = movedItemCount,
                            skippedCount = skippedItemCount,
                            boxName = boxName,
                            boxReturned = boxReturnedToInventory,
                            wornCount = 0,
                        ),
                        destFolderId = destFolderId,
                        unpackedItemCount = verification.verifiedCount,
                        sourceBoxItemId = resolvedSourceBoxItemId,
                        movedItemCount = movedItemCount,
                        skippedItemCount = skippedItemCount,
                    )
                }
                onUnpackSucceeded()
            } else {
                // A timed-out no-copy move can arrive after verification stops. Never remove its destination.
                if (verification.verifiedCount == 0 && movedItemCount == 0) {
                    try {
                        gateway.removeInventoryFolderAsync(destFolderId)
                    } catch (err: CancellationException) {
                        throw err
                    } catch (_: Exception) {
                        // Best-effort rollback; preserve the original unconfirmed state below.
                    }
                }
                val hasNoCopyContents = resolvedContents.any { (it.ownerMask and InventoryItem.PERM_COPY) == 0L }
                _unpackProgress.value = UnpackProgressState.Unconfirmed(
                    itemName = boxName,
                    reason = UiText.PluralResource(
                        ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_UNCONFIRMED_TIMEOUT),
                        expectedCount,
                        verification.verifiedCount,
                        expectedCount,
                        boxName,
                    ),
                    boxLocalId = targetObj.localId,
                    hasNoCopyContents = hasNoCopyContents,
                    recoveryFence = recoveryFence,
                )
            }
        } catch (err: CancellationException) {
            // Once any irreversible transfer might have reached the simulator, leave the box
            // and destination intact. Even before dispatch, never take a box through a stale fence.
            if (!boxCleanedUp && gateway.isConnected() && !moveDispatchMayHaveStarted &&
                targetReadFence?.isCurrent() != false && (!moveBatchPlanned || moveFenceForCleanup?.isCurrent() == true)
            ) {
                val matchedObj = rezzedObj ?: try {
                    findRezzedBoxCandidate(inspectCandidates = false)
                } catch (_: Exception) {
                    null
                }
                if (matchedObj != null) {
                    val _ = cleanupRezzedBox(matchedObj)
                } else {
                    withContext(NonCancellable) {
                        refreshNoCopySourceFolder()
                    }
                }
            }
            throw err
        }
    }

    private suspend fun takeNoCopyBoxAndCaptureReturnedId(
        boxName: String,
        takeBox: () -> Boolean,
    ): UUID? = coroutineScope {
        val targetFolderId = gateway.objectsFolderId()?.takeIf { it != ZERO_UUID }
        val existingItemIds = targetFolderId?.let { gateway.folderItemIds(it) }.orEmpty()
        val liveDeliveredId = CompletableDeferred<UUID>()

        val deliveryWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
            gateway.inventoryDeliveries.collect { event ->
                val matchingObjects = event.items.filter { deliveredItem ->
                    deliveredItem.assetType == AT_OBJECT &&
                        deliveredItem.id !in existingItemIds &&
                        (targetFolderId == null || deliveredItem.parentId == targetFolderId)
                }
                val matched = matchingObjects.firstOrNull { it.name.equals(boxName, ignoreCase = true) }
                    ?: matchingObjects.firstOrNull()
                if (matched != null) {
                    val _ = liveDeliveredId.complete(matched.id)
                }
            }
        }

        var resolvedId: UUID? = null
        try {
            if (runCatching(takeBox).getOrDefault(false)) {
                resolvedId = withTimeoutOrNull(timing.returnDeliveryTimeoutMs) {
                    liveDeliveredId.await()
                }
                if (resolvedId == null && targetFolderId != null) {
                    val fallbackBudgetMs = (timing.returnMaxTimeoutMs - timing.returnDeliveryTimeoutMs).coerceAtLeast(0L)
                    var elapsedFallbackMs = 0L
                    var done = false
                    while (!done) {
                        try {
                            gateway.fetchInventoryFolder(targetFolderId, force = true)
                        } catch (err: CancellationException) {
                            throw err
                        } catch (_: Exception) {
                            // Best-effort folder refresh; keep polling until bounded timeout expires.
                        }

                        if (liveDeliveredId.isCompleted) {
                            resolvedId = liveDeliveredId.await()
                            done = true
                        } else {
                            val newlyArrivedIds = gateway.folderItemIds(targetFolderId) - existingItemIds
                            val diffMatch = newlyArrivedIds.firstOrNull()
                            if (diffMatch != null) {
                                resolvedId = diffMatch
                                done = true
                            } else {
                                val stepMs = timing.returnPollIntervalMs.coerceAtMost(fallbackBudgetMs - elapsedFallbackMs)
                                if (stepMs <= 0L) {
                                    done = true
                                } else {
                                    delay(stepMs)
                                    elapsedFallbackMs += stepMs
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            deliveryWatcher.cancel()
        }
        resolvedId
    }

    private suspend fun runRezzedObjectUnpack(
        obj: SimObject,
        boxName: String,
        alsoWear: Boolean,
        tryOn: Boolean = false,
    ) {
        val initialObj = obj.fullId?.let { obj }
            ?: gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId }
            ?: obj
        val initialProps = initialObj.fullId?.let { gateway.objectProperties()[it] }
        if (!ObjectPermissionsLogic.canUnpackObject(
                objectProperties = initialProps,
                objectOwnerId = initialObj.ownerId ?: obj.ownerId,
                agentId = gateway.selfId(),
                activeGroupId = gateway.activeGroupId(),
            )
        ) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_NOT_OWNER), boxName),
            )
            return
        }

        val targetReadFence = initialObj.fullId?.let { gateway.captureTaskInventoryTransferFence(obj.localId, it) }
        val loadResult = loadTaskInventory(obj, reuseCached = false)
        if (targetReadFence?.isCurrent() == false) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPY_DELIVERY_UNVERIFIED), boxName),
            )
            return
        }
        if (loadResult.failureReason != null) {
            _unpackProgress.value = UnpackProgressState.Error(boxName, UiText.DynamicString(loadResult.failureReason))
            return
        }
        val contents = loadResult.items
        if (contents == null) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_TIMEOUT_READING), boxName),
            )
            return
        }
        if (contents.isEmpty()) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_NO_COPYABLE), boxName),
            )
            return
        }

        val resolvedObj = obj.fullId?.let { obj }
            ?: gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId }
            ?: obj
        val resolvedProps = resolvedObj.fullId?.let { gateway.objectProperties()[it] }
        val eligibility = ObjectPermissionsLogic.evaluateBulkUnpackEligibility(
            objectProperties = resolvedProps,
            objectOwnerId = resolvedObj.ownerId ?: obj.ownerId,
            items = contents,
            agentId = gateway.selfId(),
            activeGroupId = gateway.activeGroupId(),
        )
        if (!eligibility.hasEligibleItems) {
            val reason = if (eligibility.skippedNotOwnerCount > 0 && eligibility.skippedNoCopyCount == 0) {
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_NOT_OWNER), boxName)
            } else {
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_NO_COPYABLE), boxName)
            }
            _unpackProgress.value = UnpackProgressState.Error(boxName, reason)
            return
        }

        if (!gateway.canOpenInventory()) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)),
            )
            return
        }
        if (!gateway.canEditObject(localId = obj.localId, objectId = resolvedObj.fullId)) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED)),
            )
            return
        }

        val eligibleContents = eligibility.eligibleItems
        val expectedCount = eligibleContents.size
        val movedItemCount = eligibility.movableCount
        val skippedItemCount = eligibility.skippedNotOwnerCount + eligibility.skippedNoCopyCount
        val moveFence = if (movedItemCount > 0) {
            targetReadFence
        } else {
            null
        }
        if (!approveBulkMove(boxName, movedItemCount, resolvedObj, contents, resolvedProps, moveFence)) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_MOVE_CONFIRM_CANCELLED)),
            )
            return
        }
        _unpackProgress.value = UnpackProgressState.Working(
            boxName,
            UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_COPYING_TO_INVENTORY), expectedCount, expectedCount),
        )
        val parentId = gateway.receivedItemsOrObjectsFolderId()
        val destFolderId = try {
            gateway.createInventoryFolderAsync(parentId, boxName)
        } catch (err: CancellationException) {
            throw err
        } catch (_: Exception) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                messages.folderCreateFailed(boxName),
            )
            return
        }

        val verification = copyAndVerifyDelivery(
            boxLocalId = obj.localId,
            destFolderId = destFolderId,
            contents = eligibleContents,
            moveFence = moveFence,
            approvedObject = resolvedObj.takeIf { moveFence != null },
            approvedProperties = resolvedProps,
            onProgress = { verified, expected ->
                _unpackProgress.value = UnpackProgressState.Working(
                    boxName,
                    if (verified > 0) {
                        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_VERIFYING_PROGRESS), verified, expected)
                    } else {
                        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_VERIFYING_INVENTORY))
                    },
                )
            },
        )

        if (verification.verifiedCount == 0 || moveFence?.isCurrent() == false) {
            // A late no-copy delivery may still target this folder; deleting it risks item loss.
            if (movedItemCount == 0) {
                try {
                    gateway.removeInventoryFolderAsync(destFolderId)
                } catch (err: CancellationException) {
                    throw err
                } catch (_: Exception) {
                    // Best-effort rollback; preserve the original unpack error below.
                }
            }
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                if (verification.fetchFailed) {
                    messages.folderRefreshFailed(boxName)
                } else {
                    UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_NO_ITEMS_ARRIVED), expectedCount, boxName, expectedCount)
                },
            )
            return
        }

        if (movedItemCount > 0) {
            gateway.requestTaskInventory(obj.localId)
        }

        if (verification.verifiedCount < expectedCount) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_PARTIAL_TIMEOUT),
                    expectedCount,
                    verification.verifiedCount,
                    expectedCount,
                    boxName,
                ),
            )
            return
        }

        if (alsoWear) {
            val wearResult = try {
                if (tryOn) {
                    gateway.tryOnFolderOutfitItemsResult(destFolderId, boxName)
                } else {
                    gateway.wearFolderOutfitItemsResult(destFolderId)
                }
            } catch (err: CancellationException) {
                throw err
            } catch (_: Exception) {
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    messages.wearFailed(boxName),
                )
                return
            }
            when (wearResult) {
                is OutfitActionResult.Success -> {
                    val worn = wearResult.itemCount
                    _unpackProgress.value = UnpackProgressState.Done(
                        itemName = boxName,
                        summary = formatUnpackDoneSummary(
                            verifiedCount = verification.verifiedCount,
                            movedCount = movedItemCount,
                            skippedCount = skippedItemCount,
                            boxName = boxName,
                            boxReturned = false,
                            wornCount = worn,
                        ),
                        destFolderId = destFolderId,
                        unpackedItemCount = verification.verifiedCount,
                        sourceBoxItemId = null,
                        movedItemCount = movedItemCount,
                        skippedItemCount = skippedItemCount,
                    )
                }

                is OutfitActionResult.Failed,
                is OutfitActionResult.BlockedByRlva,
                OutfitActionResult.NotConnected,
                is OutfitActionResult.MandatoryBodyPart,
                is OutfitActionResult.UnsupportedItem,
                is OutfitActionResult.NotWorn,
                is OutfitActionResult.AttachmentLimitReached,
                -> {
                    _unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        UiText.DynamicString(wearResult.toUserMessage()),
                    )
                    return
                }
            }
        } else {
            _unpackProgress.value = UnpackProgressState.Done(
                itemName = boxName,
                summary = formatUnpackDoneSummary(
                    verifiedCount = verification.verifiedCount,
                    movedCount = movedItemCount,
                    skippedCount = skippedItemCount,
                    boxName = boxName,
                    boxReturned = false,
                    wornCount = 0,
                ),
                destFolderId = destFolderId,
                unpackedItemCount = verification.verifiedCount,
                sourceBoxItemId = null,
                movedItemCount = movedItemCount,
                skippedItemCount = skippedItemCount,
            )
        }
        onUnpackSucceeded()
    }

    private suspend fun loadTaskInventory(
        obj: SimObject,
        reuseCached: Boolean,
        requireFreshReply: Boolean = false,
    ): TaskInventoryLoadOutcome {
        var objId = obj.fullId
            ?: gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId }?.fullId
        if (reuseCached && objId != null) {
            val cached = (gateway.taskInventoryStates()[objId] as? TaskInventoryLoadState.Loaded)?.items
                ?: gateway.taskInventories()[objId]?.takeIf { it.isNotEmpty() }
            if (cached != null) {
                return TaskInventoryLoadOutcome(items = cached, failureReason = null)
            }
        }
        val priorState = objId?.let { gateway.taskInventoryStates()[it] }
        gateway.requestTaskInventory(obj.localId)
        for (attempt in 0 until timing.taskInventoryPollAttempts) {
            delay(timing.taskInventoryPollDelayMs)
            if (objId == null) {
                objId = gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId }?.fullId
            }
            val resolvedObjId = objId
            if (resolvedObjId != null) {
                when (val st = gateway.taskInventoryStates()[resolvedObjId]) {
                    is TaskInventoryLoadState.Loaded -> {
                        if (!requireFreshReply || st !== priorState) {
                            return TaskInventoryLoadOutcome(items = st.items, failureReason = null)
                        }
                    }

                    is TaskInventoryLoadState.Failed -> {
                        return TaskInventoryLoadOutcome(items = null, failureReason = st.reason)
                    }

                    TaskInventoryLoadState.Loading -> {
                        // Wait for the fresh RequestTaskInventory transfer to finish.
                    }

                    null -> {
                        if (reuseCached) {
                            val fetched = gateway.taskInventories()[resolvedObjId]
                            if (!fetched.isNullOrEmpty()) {
                                return TaskInventoryLoadOutcome(items = fetched, failureReason = null)
                            }
                        }
                    }
                }
            }
        }
        return TaskInventoryLoadOutcome(items = null, failureReason = null)
    }

    private suspend fun copyAndVerifyDelivery(
        boxLocalId: Long,
        destFolderId: UUID,
        contents: List<TaskInventoryItem>,
        moveFence: TaskInventoryTransferFence? = null,
        approvedObject: SimObject? = null,
        approvedProperties: ObjectPropertiesInfo? = null,
        onProgress: ((verifiedCount: Int, expectedCount: Int) -> Unit)? = null,
    ): DeliveryVerificationResult = coroutineScope {
        val expectedCount = contents.size
        fun interrupted() = DeliveryVerificationResult(verifiedCount = 0, expectedCount = expectedCount, fetchFailed = true)
        if (moveFence?.isCurrent() == false) return@coroutineScope interrupted()
        val existingItemIds = gateway.folderItemIds(destFolderId)
        val deliveredIdsInDestFolder = ConcurrentHashMap.newKeySet<UUID>()

        val deliveryWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
            gateway.inventoryDeliveries.collect { event ->
                for (deliveredItem in event.items) {
                    if (deliveredItem.parentId == destFolderId && deliveredItem.id !in existingItemIds) {
                        val _ = deliveredIdsInDestFolder.add(deliveredItem.id)
                    }
                }
            }
        }

        fun currentVerifiedCount(): Int {
            val folderNewIds = gateway.folderItemIds(destFolderId) - existingItemIds
            return (folderNewIds + deliveredIdsInDestFolder).size
        }

        try {
            for (entry in contents) {
                if (moveFence != null) {
                    if (approvedObject == null || !isApprovedItemCurrent(approvedObject, approvedProperties, entry) ||
                        !moveFence.copyToFolder(destFolderId, entry.itemId)
                    ) {
                        return@coroutineScope interrupted()
                    }
                } else {
                    gateway.copyTaskInventoryToFolder(boxLocalId, destFolderId, entry.itemId)
                }
                delay(timing.copyItemDelayMs)
            }

            if (moveFence?.isCurrent() == false) return@coroutineScope interrupted()
            var verifiedCount = currentVerifiedCount()
            if (verifiedCount >= expectedCount) {
                return@coroutineScope DeliveryVerificationResult(
                    verifiedCount = verifiedCount,
                    expectedCount = expectedCount,
                    fetchFailed = false,
                )
            }

            onProgress?.invoke(verifiedCount, expectedCount)

            var lastVerifiedCount = verifiedCount
            var lastFetchFailed = false
            var elapsedMs = 0L
            var idleMs = 0L

            while (elapsedMs < timing.verifyMaxTimeoutMs && idleMs < timing.verifyIdleTimeoutMs) {
                delay(timing.verifyPollIntervalMs)
                elapsedMs += timing.verifyPollIntervalMs
                if (moveFence?.isCurrent() == false) return@coroutineScope interrupted()
                try {
                    gateway.fetchInventoryFolder(destFolderId)
                    lastFetchFailed = false
                } catch (err: CancellationException) {
                    throw err
                } catch (_: Exception) {
                    lastFetchFailed = true
                }

                if (moveFence?.isCurrent() == false) return@coroutineScope interrupted()
                verifiedCount = currentVerifiedCount()
                if (verifiedCount >= expectedCount) {
                    return@coroutineScope DeliveryVerificationResult(
                        verifiedCount = verifiedCount,
                        expectedCount = expectedCount,
                        fetchFailed = false,
                    )
                }

                if (verifiedCount > lastVerifiedCount) {
                    lastVerifiedCount = verifiedCount
                    idleMs = 0L
                    onProgress?.invoke(verifiedCount, expectedCount)
                } else {
                    idleMs += timing.verifyPollIntervalMs
                }
            }

            DeliveryVerificationResult(
                verifiedCount = verifiedCount,
                expectedCount = expectedCount,
                fetchFailed = lastFetchFailed,
            )
        } finally {
            deliveryWatcher.cancel()
        }
    }

    private fun isCurrentUnpackTarget(localId: Long, fullId: UUID?): Boolean =
        fullId != null && gateway.sceneSnapshot().any { it.localId == localId && it.fullId == fullId }

    private suspend fun approveBulkMove(
        boxName: String,
        movedCount: Int,
        obj: SimObject,
        originalContents: List<TaskInventoryItem>,
        originalProperties: ObjectPropertiesInfo?,
        moveFence: TaskInventoryTransferFence?,
    ): Boolean {
        if (movedCount == 0) return true
        val account = gateway.selfId() ?: return false
        val fullId = obj.fullId ?: return false
        if (moveFence == null || !moveFence.isCurrent() || !isCurrentUnpackTarget(obj.localId, fullId)) return false
        val confirmation = BulkUnpackMoveConfirmation(movedCount)
        _unpackProgress.value = UnpackProgressState.Working(
            boxName,
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_MOVE_CONFIRM_TITLE)),
            moveConfirmation = confirmation,
        )
        if (!confirmation.awaitApproval() || !gateway.isConnected() || gateway.selfId() != account ||
            !moveFence.isCurrent() || !isCurrentUnpackTarget(obj.localId, fullId)
        ) {
            return false
        }

        // Consent applies to the exact loaded batch. Ask the simulator for contents
        // again without transferring anything; reject unchanged cached state, altered
        // item IDs/permissions/owners, missing response or changed target identity.
        _unpackProgress.value = UnpackProgressState.Working(
            boxName,
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_READING_BOX_CONTENTS)),
        )
        gateway.inspectObject(obj.localId)
        val refreshed = loadTaskInventory(obj, reuseCached = false, requireFreshReply = true).items ?: return false
        if (!moveFence.isCurrent() || gateway.selfId() != account || !isCurrentUnpackTarget(obj.localId, fullId)) return false
        val originalById = originalContents.associateBy { it.itemId }
        val refreshedById = refreshed.associateBy { it.itemId }
        if (originalById.size != originalContents.size || refreshedById.size != refreshed.size || originalById != refreshedById) return false
        val currentObj = gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId && it.fullId == fullId } ?: return false
        return currentObj.ownerId == obj.ownerId && gateway.objectProperties()[fullId] == originalProperties
    }

    /** Each packet remains limited to an unchanged, currently eligible approved task item. */
    private fun isApprovedItemCurrent(
        obj: SimObject,
        properties: ObjectPropertiesInfo?,
        entry: TaskInventoryItem,
    ): Boolean {
        val fullId = obj.fullId ?: return false
        val current = gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId && it.fullId == fullId } ?: return false
        if (current.ownerId != obj.ownerId || gateway.objectProperties()[fullId] != properties) return false
        val items = (gateway.taskInventoryStates()[fullId] as? TaskInventoryLoadState.Loaded)?.items ?: return false
        if (items.singleOrNull { it.itemId == entry.itemId } != entry) return false
        val eligibility = ObjectPermissionsLogic.evaluateTaskItemCopyEligibility(
            objectProperties = properties,
            objectOwnerId = current.ownerId,
            item = entry,
            agentId = gateway.selfId(),
            activeGroupId = gateway.activeGroupId(),
        )
        return eligibility == ObjectPermissionsLogic.TaskItemCopyEligibility.ELIGIBLE ||
            eligibility == ObjectPermissionsLogic.TaskItemCopyEligibility.ELIGIBLE_MOVE
    }

    private fun formatUnpackDoneSummary(
        verifiedCount: Int,
        movedCount: Int,
        skippedCount: Int,
        boxName: String,
        boxReturned: Boolean,
        wornCount: Int,
    ): UiText {
        val actualMoved = movedCount.coerceAtMost(verifiedCount).coerceAtLeast(0)
        val copiedCount = (verifiedCount - actualMoved).coerceAtLeast(0)
        val baseSummary: UiText = when {
            actualMoved == 0 -> when {
                wornCount > 0 -> UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPIED_AND_WEARING),
                    UiText.PluralResource(
                        ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT),
                        verifiedCount,
                        verifiedCount,
                    ),
                    boxName,
                    UiText.PluralResource(
                        ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT),
                        wornCount,
                        wornCount,
                    ),
                )

                boxReturned -> UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_COPIED_AND_RETURNED),
                    verifiedCount,
                    verifiedCount,
                    boxName,
                )

                else -> UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_COPIED_INTO_FOLDER),
                    verifiedCount,
                    verifiedCount,
                    boxName,
                )
            }

            copiedCount == 0 -> when {
                wornCount > 0 -> UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_MOVED_AND_WEARING),
                    UiText.PluralResource(
                        ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT),
                        actualMoved,
                        actualMoved,
                    ),
                    boxName,
                    UiText.PluralResource(
                        ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT),
                        wornCount,
                        wornCount,
                    ),
                )

                boxReturned -> UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_MOVED_AND_RETURNED),
                    actualMoved,
                    actualMoved,
                    boxName,
                )

                else -> UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_MOVED_INTO_FOLDER),
                    actualMoved,
                    actualMoved,
                    boxName,
                )
            }

            else -> {
                val copiedPart = UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT),
                    copiedCount,
                    copiedCount,
                )
                val movedPart = UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT),
                    actualMoved,
                    actualMoved,
                )
                when {
                    wornCount > 0 -> UiText.StringResource(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPIED_AND_MOVED_WEARING),
                        copiedPart,
                        movedPart,
                        boxName,
                        UiText.PluralResource(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT),
                            wornCount,
                            wornCount,
                        ),
                    )

                    boxReturned -> UiText.StringResource(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPIED_AND_MOVED_RETURNED),
                        copiedPart,
                        movedPart,
                        boxName,
                    )

                    else -> UiText.StringResource(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_COPIED_AND_MOVED_INTO_FOLDER),
                        copiedPart,
                        movedPart,
                        boxName,
                    )
                }
            }
        }
        return if (skippedCount > 0) {
            UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.UNPACK_SUMMARY_WITH_SKIPPED),
                baseSummary,
                UiText.PluralResource(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_SKIPPED_ITEM_COUNT),
                    skippedCount,
                    skippedCount,
                ),
            )
        } else {
            baseSummary
        }
    }

    private data class TaskInventoryLoadOutcome(
        val items: List<TaskInventoryItem>?,
        val failureReason: String?,
    )

    private data class DeliveryVerificationResult(
        val verifiedCount: Int,
        val expectedCount: Int,
        val fetchFailed: Boolean,
    )
}

private val ZERO_UUID: UUID = UUID(0L, 0L)
private const val AT_OBJECT: Int = 6
private const val AT_LINK: Int = 24

/**
 * True when [item]'s parent folder can host a newly created unpack destination folder.
 *
 * Rejects the zero UUID, read-only Library folders/items, Current Outfit Folder (COF) and its
 * descendants, and Trash and its descendants so unpacking boxes from those locations routes to
 * a writable personal folder instead of failing after the box has rezzed.
 */
fun isWritableUnpackParentFolder(
    inventory: InventoryState,
    item: InventoryItem,
): Boolean {
    val parentId = item.parentId
    if (parentId == ZERO_UUID) return false
    if (inventory.isLibraryItem(item)) return false
    if (inventory.isCurrentOutfitFolder(parentId)) return false
    if (inventory.isItemInTrash(item)) return false
    return true
}

/**
 * Resolves a writable personal inventory folder for unpacked box destinations, preferring
 * [preferredFallbackId] (typically `receivedItemsOrObjectsFolderId()`) when it is writable and
 * falling back to personal Received Items, personal Objects, or personal inventory root.
 */
fun resolvePersonalUnpackFallbackFolderId(
    inventory: InventoryState,
    preferredFallbackId: UUID,
): UUID {
    val trashId = inventory.trashFolderId()
    val preferredWritable = preferredFallbackId != ZERO_UUID &&
        !inventory.isLibraryFolder(preferredFallbackId) &&
        !inventory.isCurrentOutfitFolder(preferredFallbackId) &&
        (trashId == null || !inventory.isInSubtree(preferredFallbackId, trashId))
    if (preferredWritable) return preferredFallbackId
    return inventory.receivedItemsFolderId()
        ?: inventory.personalSystemFolderId(6)
        ?: inventory.rootId
        ?: preferredFallbackId
}

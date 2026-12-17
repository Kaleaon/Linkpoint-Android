package app.linkpoint.viewer

import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CancellationException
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Progress state for the Inventory boxed-object and in-world Quick Unpacker flows. */
sealed class UnpackProgressState {
    data object Idle : UnpackProgressState()
    data class Working(val itemName: String, val stepLabel: String) : UnpackProgressState()
    data class Done(val itemName: String, val summary: String) : UnpackProgressState()
    data class Unconfirmed(
        val itemName: String,
        val reason: String,
        val boxLocalId: Long,
        val hasNoCopyContents: Boolean = false,
    ) : UnpackProgressState()
    data class Error(val itemName: String, val reason: String) : UnpackProgressState()
}

/** Typed outcome for copying a single item from an in-world object's task inventory into Inventory. */
sealed class TaskItemCopyResult {
    data class Verified(val itemName: String, val destFolderId: UUID) : TaskItemCopyResult()
    data class Unconfirmed(val itemName: String, val reason: String) : TaskItemCopyResult()
    data class PermissionDenied(val itemName: String, val reason: String) : TaskItemCopyResult()
    data class Error(val itemName: String, val reason: String) : TaskItemCopyResult()
}

/**
 * Narrow session boundary used by [BoxUnpackCoordinator].
 * Intentionally omits destructive object deletion so automated unpack flows can never delete resident boxes.
 */
internal interface BoxUnpackGateway {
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
    fun rezInventoryItem(item: InventoryItem): Vec3
    fun inspectObject(localId: Long)
    fun requestTaskInventory(localId: Long)
    suspend fun createInventoryFolderAsync(parentId: UUID, name: String): UUID
    fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID)
    suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean = false)
    fun takeObject(localId: Long)
    fun wearFolderOutfitItems(folderId: UUID): Int
}

internal data class BoxUnpackTiming(
    val rezPollAttempts: Int = 16,
    val rezPollDelayMs: Long = 300L,
    val taskInventoryPollAttempts: Int = 20,
    val taskInventoryPollDelayMs: Long = 350L,
    val copyItemDelayMs: Long = 60L,
    val verifyPollIntervalMs: Long = 500L,
    val verifyIdleTimeoutMs: Long = 4_000L,
    val verifyMaxTimeoutMs: Long = 30_000L,
)

internal data class BoxUnpackMessages(
    val folderCreateFailed: (boxName: String) -> String = { boxName ->
        "Could not create a folder in inventory for \"$boxName\"."
    },
    val folderRefreshFailed: (boxName: String) -> String = { boxName ->
        "Copied contents to \"$boxName\", but could not refresh the folder to verify items."
    },
    val wearFailed: (boxName: String) -> String = { boxName ->
        "Copied contents to \"$boxName\", but could not wear the outfit items."
    },
)

/**
 * Serialized coordinator for both inventory-box unpacking (`unpackBoxItem`) and already-rezzed
 * in-world object unpacking (`unpackRezzedObject`).
 *
 * Guarantees single-flight execution, explicit folder-creation error handling without parent
 * fallback, full expected-count delivery verification strictly in the destination folder, and
 * non-destructive recovery via `takeObject` (never destructive deletion).
 */
internal class BoxUnpackCoordinator(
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

    fun reset() {
        val jobToCancel = synchronized(activeJobLock) {
            val current = activeJob
            activeJob = null
            current
        }
        jobToCancel?.cancel()
        _unpackProgress.value = UnpackProgressState.Idle
    }

    fun recordDelivery(itemName: String, summary: String) {
        synchronized(activeJobLock) {
            if (activeJob?.isActive == true) return
        }
        _unpackProgress.value = UnpackProgressState.Done(itemName, summary)
    }

    /**
     * Unpacks a boxed Inventory object (`assetType == 6`) by rezzing it briefly in front of the
     * avatar, matching only a newly rezzed object owned by the resident, fetching its task
     * inventory, copying all contents into a newly created matching folder, verifying full
     * delivery in that folder, and returning the box to Inventory via `takeObject`.
     */
    fun unpackBoxItem(item: InventoryItem) {
        val boxName = item.name.ifBlank { "Unpacked Item" }
        launchSingleFlight(
            itemName = boxName,
            initialStepLabel = "Rezzing box in front of avatar…",
        ) {
            runInventoryBoxUnpack(item, boxName)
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
    ) {
        val objId = obj.fullId
        val boxName = displayName?.takeIf { it.isNotBlank() }
            ?: objId?.let { gateway.objectProperties()[it]?.name }?.takeIf { it.isNotBlank() }
            ?: "Unpacked Object"
        launchSingleFlight(
            itemName = boxName,
            initialStepLabel = "Reading contents inside \"$boxName\"…",
        ) {
            runRezzedObjectUnpack(obj, boxName, alsoWear)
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
        val itemName = item.name.ifBlank { "Item" }
        val objId = obj.fullId
            ?: gateway.sceneSnapshot().firstOrNull { it.localId == obj.localId }?.fullId
        val objectProperties = objId?.let { gateway.objectProperties()[it] }
        when (
            ObjectPermissionsLogic.evaluateTaskItemCopyEligibility(
                objectProperties = objectProperties,
                objectOwnerId = obj.ownerId,
                item = item,
                agentId = gateway.selfId(),
                activeGroupId = gateway.activeGroupId(),
            )
        ) {
            ObjectPermissionsLogic.TaskItemCopyEligibility.NOT_OWNER -> {
                return TaskItemCopyResult.PermissionDenied(
                    itemName = itemName,
                    reason = "You do not have permission to copy \"$itemName\" from this object.",
                )
            }

            ObjectPermissionsLogic.TaskItemCopyEligibility.NO_COPY_PERMISSION -> {
                return TaskItemCopyResult.PermissionDenied(
                    itemName = itemName,
                    reason = "\"$itemName\" does not have copy permission.",
                )
            }

            ObjectPermissionsLogic.TaskItemCopyEligibility.ELIGIBLE -> Unit
        }

        val verification = copyAndVerifyDelivery(
            boxLocalId = obj.localId,
            destFolderId = destFolderId,
            contents = listOf(item),
            onProgress = null,
        )
        return when {
            verification.verifiedCount >= 1 -> {
                TaskItemCopyResult.Verified(itemName = itemName, destFolderId = destFolderId)
            }

            verification.fetchFailed -> {
                TaskItemCopyResult.Error(
                    itemName = itemName,
                    reason = "Could not verify delivery of \"$itemName\" in Inventory.",
                )
            }

            else -> {
                TaskItemCopyResult.Unconfirmed(
                    itemName = itemName,
                    reason = "\"$itemName\" did not arrive in Inventory before timeout.",
                )
            }
        }
    }

    private fun launchSingleFlight(
        itemName: String,
        initialStepLabel: String,
        block: suspend () -> Unit,
    ) {
        val jobToStart: Job = synchronized(activeJobLock) {
            if (activeJob?.isActive == true) {
                return
            }
            if (!gateway.isConnected()) {
                _unpackProgress.value = UnpackProgressState.Error(itemName, "Not connected to a region.")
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
                        e.message ?: "Unpacking failed.",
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

    private suspend fun runInventoryBoxUnpack(item: InventoryItem, boxName: String) {
        val beforeLocalIds = gateway.sceneSnapshot().map { it.localId }.toSet()
        val selfId = gateway.selfId()
        val rezTarget = gateway.rezInventoryItem(item)

        var rezzedObj: SimObject? = null
        var boxReturned = false
        val inspectedLocalIds = HashSet<Long>()

        fun findRezzedBoxCandidate(inspectCandidates: Boolean = false): SimObject? {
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

        fun returnBoxToInventory(localId: Long) {
            if (!boxReturned) {
                boxReturned = true
                val _ = runCatching { gateway.takeObject(localId) }
            }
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
                    "Box did not rez here. Check that this parcel allows building/rezzing, or move to a sandbox.",
                )
                return
            }

            _unpackProgress.value = UnpackProgressState.Working(boxName, "Reading contents inside box…")
            gateway.inspectObject(targetObj.localId)
            val loadResult = loadTaskInventory(targetObj, reuseCached = false)
            if (loadResult.failureReason != null) {
                returnBoxToInventory(targetObj.localId)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    "${loadResult.failureReason} Box returned to Inventory.",
                )
                return
            }

            val resolvedContents = loadResult.items
            if (resolvedContents == null) {
                returnBoxToInventory(targetObj.localId)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    "Timed out reading contents of \"$boxName\". Box returned to Inventory.",
                )
                return
            }

            if (resolvedContents.isEmpty()) {
                returnBoxToInventory(targetObj.localId)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    "No copyable items were found inside \"$boxName\" (it may use a touch-to-unpack script — try wearing or touching it in-world). Box returned to Inventory.",
                )
                return
            }

            val expectedCount = resolvedContents.size
            _unpackProgress.value = UnpackProgressState.Working(
                boxName,
                "Creating folder & copying $expectedCount item${if (expectedCount == 1) "" else "s"}…",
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
                returnBoxToInventory(targetObj.localId)
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    "${messages.folderCreateFailed(boxName)} Box returned to Inventory.",
                )
                return
            }

            val verification = copyAndVerifyDelivery(
                boxLocalId = targetObj.localId,
                destFolderId = destFolderId,
                contents = resolvedContents,
                onProgress = { verified, expected ->
                    _unpackProgress.value = UnpackProgressState.Working(
                        boxName,
                        if (verified > 0) {
                            "Verifying copied items ($verified/$expected)…"
                        } else {
                            "Verifying copied items in Inventory…"
                        },
                    )
                },
            )

            if (verification.verifiedCount >= expectedCount) {
                _unpackProgress.value = UnpackProgressState.Working(boxName, "Returning box to Inventory…")
                returnBoxToInventory(targetObj.localId)
                _unpackProgress.value = UnpackProgressState.Done(
                    boxName,
                    "Copied ${verification.verifiedCount} item${if (verification.verifiedCount == 1) "" else "s"} into \"$boxName\" and returned the box to Inventory.",
                )
                onUnpackSucceeded()
            } else {
                val hasNoCopyContents = resolvedContents.any { (it.ownerMask and InventoryItem.PERM_COPY) == 0L }
                _unpackProgress.value = UnpackProgressState.Unconfirmed(
                    itemName = boxName,
                    reason = "Verified ${verification.verifiedCount} of $expectedCount item${if (expectedCount == 1) "" else "s"} in \"$boxName\" before timeout, so the box stayed in-world.",
                    boxLocalId = targetObj.localId,
                    hasNoCopyContents = hasNoCopyContents,
                )
            }
        } catch (err: CancellationException) {
            if (!boxReturned && gateway.isConnected()) {
                val matchedObj = rezzedObj ?: try {
                    findRezzedBoxCandidate(inspectCandidates = false)
                } catch (_: Exception) {
                    null
                }
                if (matchedObj != null) {
                    returnBoxToInventory(matchedObj.localId)
                } else {
                    withContext(NonCancellable) {
                        refreshNoCopySourceFolder()
                    }
                }
            }
            throw err
        }
    }

    private suspend fun runRezzedObjectUnpack(
        obj: SimObject,
        boxName: String,
        alsoWear: Boolean,
    ) {
        val loadResult = loadTaskInventory(obj, reuseCached = false)
        if (loadResult.failureReason != null) {
            _unpackProgress.value = UnpackProgressState.Error(boxName, loadResult.failureReason)
            return
        }
        val contents = loadResult.items
        if (contents == null) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                "Timed out reading contents of \"$boxName\".",
            )
            return
        }
        if (contents.isEmpty()) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                "No copyable items were found inside \"$boxName\" (it may use a touch-to-unpack script — try touching it in-world).",
            )
            return
        }

        val expectedCount = contents.size
        _unpackProgress.value = UnpackProgressState.Working(
            boxName,
            "Copying $expectedCount item${if (expectedCount == 1) "" else "s"} to Inventory…",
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
            contents = contents,
            onProgress = { verified, expected ->
                _unpackProgress.value = UnpackProgressState.Working(
                    boxName,
                    if (verified > 0) {
                        "Verifying copied items ($verified/$expected)…"
                    } else {
                        "Verifying copied items in Inventory…"
                    },
                )
            },
        )

        if (verification.verifiedCount == 0) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                if (verification.fetchFailed) {
                    messages.folderRefreshFailed(boxName)
                } else {
                    "No items arrived in \"$boxName\" (0 of $expectedCount verified). Check your inventory or try unpacking again."
                },
            )
            return
        }

        if (verification.verifiedCount < expectedCount) {
            _unpackProgress.value = UnpackProgressState.Error(
                boxName,
                "Only verified ${verification.verifiedCount} of $expectedCount item${if (expectedCount == 1) "" else "s"} in \"$boxName\" before timeout. The object was left in-world.",
            )
            return
        }

        if (alsoWear) {
            val worn = try {
                gateway.wearFolderOutfitItems(destFolderId)
            } catch (err: CancellationException) {
                throw err
            } catch (_: Exception) {
                _unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    messages.wearFailed(boxName),
                )
                return
            }
            _unpackProgress.value = UnpackProgressState.Done(
                boxName,
                if (worn > 0) {
                    "Copied ${verification.verifiedCount} item${if (verification.verifiedCount == 1) "" else "s"} to \"$boxName\" and wearing $worn item${if (worn == 1) "" else "s"}."
                } else {
                    "Copied ${verification.verifiedCount} item${if (verification.verifiedCount == 1) "" else "s"} into \"$boxName\"."
                },
            )
        } else {
            _unpackProgress.value = UnpackProgressState.Done(
                boxName,
                "Copied ${verification.verifiedCount} item${if (verification.verifiedCount == 1) "" else "s"} into \"$boxName\".",
            )
        }
        onUnpackSucceeded()
    }

    private suspend fun loadTaskInventory(
        obj: SimObject,
        reuseCached: Boolean,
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
                        return TaskInventoryLoadOutcome(items = st.items, failureReason = null)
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
        onProgress: ((verifiedCount: Int, expectedCount: Int) -> Unit)? = null,
    ): DeliveryVerificationResult = coroutineScope {
        val expectedCount = contents.size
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
                gateway.copyTaskInventoryToFolder(boxLocalId, destFolderId, entry.itemId)
                delay(timing.copyItemDelayMs)
            }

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
                try {
                    gateway.fetchInventoryFolder(destFolderId)
                    lastFetchFailed = false
                } catch (err: CancellationException) {
                    throw err
                } catch (_: Exception) {
                    lastFetchFailed = true
                }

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
private const val AT_LINK: Int = 24

/**
 * True when [item]'s parent folder can host a newly created unpack destination folder.
 *
 * Rejects the zero UUID, read-only Library folders/items, Current Outfit Folder (COF) and its
 * descendants, and Trash and its descendants so unpacking boxes from those locations routes to
 * a writable personal folder instead of failing after the box has rezzed.
 */
internal fun isWritableUnpackParentFolder(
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
internal fun resolvePersonalUnpackFallbackFolderId(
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

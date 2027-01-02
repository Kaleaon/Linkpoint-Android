package app.linkpoint.core.inventory

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.IOException
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Thrown by [InventoryRepository.deleteItemsWithVersions] / [InventoryRepository.deleteItems] when
 * one or more items in a batch succeeded (or returned updated category versions) before another
 * item failed with a non-fallback error.
 */
class PartialBatchDeleteException(
    val partialResult: AisMutationResult<List<Boolean>>,
    val firstError: Throwable,
    val failedIndices: Set<Int> = emptySet(),
) : Exception(firstError.message ?: "Partial batch delete failure", firstError)

/**
 * Thrown by [InventoryRepository.createLinksWithVersions] / [InventoryRepository.createLinks] when
 * earlier chunks created links (or returned updated category versions) before a later chunk failed
 * with a non-fallback error.
 */
class PartialBatchCreateLinksException(
    val partialResult: AisMutationResult<List<String?>>,
    val firstError: Throwable,
    val failedIndices: Set<Int> = emptySet(),
) : Exception(firstError.message ?: "Partial batch link creation failure", firstError)

/**
 * Thrown by [InventoryRepository.updateItemsPropertiesWithVersions] when one or more items in a
 * batch succeeded (or returned updated category versions) before another item failed with a
 * non-fallback error.
 */
class PartialBatchUpdateItemPropertiesException(
    val partialResult: AisMutationResult<List<String?>>,
    val firstError: Throwable,
    val failedIndices: Set<Int> = emptySet(),
) : Exception(firstError.message ?: "Partial batch item property update failure", firstError)

/** Input entry for a batched folder deletion via [InventoryRepository.deleteFolders]. */
data class FolderDeleteRequest(
    val folderId: String,
    val parentFolderId: String? = null,
)

/** Per-folder outcome of a batched folder deletion via [InventoryRepository.deleteFolders]. */
data class FolderDeleteOutcome(
    val folderId: String,
    val deleted: Boolean,
    val error: Throwable? = null,
    val usedAis: Boolean = false,
) {
    val succeeded: Boolean get() = deleted && error == null
}

/** Snapshot of a folder's direct child subfolders and items used to reconcile AISv3 creation faults. */
data class FolderReconciliationSnapshot(
    val folders: List<InventoryFolder> = emptyList(),
    val items: List<InventoryItem> = emptyList(),
)

/**
 * Captures pre-call folder children and refreshes the target folder from the server before
 * [InventoryRepository] falls back to UDP after an ambiguous AISv3 `SERVICE_FAULT`.
 */
interface FolderReconciler {
    /** Returns the currently known direct children of [folderId] prior to an AISv3 creation attempt, or `null` if unavailable. */
    fun snapshotFolder(folderId: String): FolderReconciliationSnapshot?

    /**
     * Refreshes [folderId] from the server and returns its authoritative direct children.
     * Returning `null` or throwing indicates server state could not be confirmed (fail closed).
     */
    suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot?
}

class InventoryRepository(
    private val aisClient: AisOperations?,
    private val udpDataSource: UdpInventoryDataSource,
    private val onUdpFolderMutated: ((folderId: String) -> Unit)? = null,
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val mutationGate: InventoryMutationGate = InventoryMutationGate.AllowAll,
    private val folderReconciler: FolderReconciler? = null,
) {
    init {
        require(failureThreshold >= 1) { "failureThreshold must be >= 1, got $failureThreshold" }
        require(cooldownMs >= 0L) { "cooldownMs must be >= 0, got $cooldownMs" }
    }

    internal enum class AisOperation {
        MOVE_CATEGORY,
        CREATE_FOLDER,
        RENAME_FOLDER,
        UPDATE_CATEGORY_THUMBNAIL,
        DELETE_FOLDER,
        PURGE_FOLDER,
        MOVE_ITEM,
        RENAME_ITEM,
        UPDATE_ITEM_PROPERTIES,
        UPDATE_ITEM_THUMBNAIL,
        DELETE_ITEM,
        CREATE_LINK,
    }

    private enum class BreakerState {
        CLOSED,
        OPEN,
    }

    private enum class AisErrorKind {
        RESOURCE_ERROR,
        UNSUPPORTED_OPERATION,
        CAPABILITY_GONE,
        SERVICE_FAULT,
        PROPAGATE,
    }

    private data class AisAttemptPermit(
        val ais: AisOperations,
        val isProbe: Boolean,
    )

    private sealed interface DeleteItemOutcome {
        data class AisSuccess(val result: AisMutationResult<Boolean>) : DeleteItemOutcome
        data object FallbackToUdp : DeleteItemOutcome
        data class PropagateError(val error: Throwable) : DeleteItemOutcome
    }

    private sealed interface DeleteFolderInternalOutcome {
        data class AisSuccess(val deleted: Boolean) : DeleteFolderInternalOutcome
        data object FallbackToUdp : DeleteFolderInternalOutcome
        data class PropagateError(val error: Throwable) : DeleteFolderInternalOutcome
    }

    private sealed interface UpdateItemPropertiesOutcome {
        data class AisSuccess(val result: AisMutationResult<String>) : UpdateItemPropertiesOutcome
        data object FallbackToUdp : UpdateItemPropertiesOutcome
        data class PropagateError(val error: Throwable) : UpdateItemPropertiesOutcome
    }

    private val breakerLock = Any()
    private var breakerState: BreakerState = BreakerState.CLOSED
    private var consecutiveServiceFaults: Int = 0
    private var openedAtMs: Long = 0L
    private var probeInFlight: Boolean = false
    private val unsupportedOperations: EnumSet<AisOperation> = EnumSet.noneOf(AisOperation::class.java)

    val isAisDisabled: Boolean
        get() = aisClient == null || synchronized(breakerLock) {
            isBreakerOpenLocked(clockMs())
        }

    val isCategoryThumbnailSupported: Boolean
        get() = aisClient != null && synchronized(breakerLock) {
            !isBreakerOpenLocked(clockMs()) && AisOperation.UPDATE_CATEGORY_THUMBNAIL !in unsupportedOperations
        }

    val isItemThumbnailSupported: Boolean
        get() = aisClient != null && synchronized(breakerLock) {
            !isBreakerOpenLocked(clockMs()) && AisOperation.UPDATE_ITEM_THUMBNAIL !in unsupportedOperations
        }

    fun resetAisFallback() {
        synchronized(breakerLock) {
            breakerState = BreakerState.CLOSED
            consecutiveServiceFaults = 0
            openedAtMs = 0L
            probeInFlight = false
            unsupportedOperations.clear()
        }
    }

    suspend fun copyCategory(
        folderId: String,
        targetFolderId: String,
    ): String {
        mutationGate.requireDestinationAllowed(targetFolderId)
        return udpDataSource.copyFolder(folderId, targetFolderId)
    }

    suspend fun moveCategory(
        folderId: String,
        targetFolderId: String,
        sourceParentFolderId: String? = null,
    ): String {
        mutationGate.requireMoveFolderAllowed(folderId, targetFolderId)
        return withFallback(
            operation = AisOperation.MOVE_CATEGORY,
            aisCall = { it.moveCategory(folderId, targetFolderId) },
            udpCall = {
                udpDataSource.moveFolder(folderId, targetFolderId).also {
                    if (sourceParentFolderId != null && sourceParentFolderId != targetFolderId) {
                        onUdpFolderMutated?.invoke(sourceParentFolderId)
                    }
                    onUdpFolderMutated?.invoke(targetFolderId)
                }
            },
        )
    }

    /**
     * Moves [folderId] to [trashFolderId] directly over the simulator UDP circuit
     * (`MoveInventoryFolder`), bypassing AISv3 HTTP so the move stays ordered behind
     * preceding UDP packets (such as `INVENTORY_OFFERED`) on the same circuit.
     */
    fun moveFolderToTrashViaUdp(
        folderId: String,
        trashFolderId: String,
        sourceParentFolderId: String? = null,
    ): String {
        mutationGate.requireMoveFolderAllowed(folderId, trashFolderId)
        return udpDataSource.moveFolder(folderId, trashFolderId).also {
            if (sourceParentFolderId != null && sourceParentFolderId != trashFolderId) {
                onUdpFolderMutated?.invoke(sourceParentFolderId)
            }
            onUdpFolderMutated?.invoke(trashFolderId)
        }
    }

    suspend fun createFolder(
        parentId: String,
        name: String,
        folderType: Int = -1,
        preferredFolderId: UUID? = null,
    ): String {
        mutationGate.requireCreateFolderAllowed(parentId)
        val udpCreate: () -> String = {
            udpDataSource.createFolder(parentId, name, folderType, preferredFolderId).also {
                onUdpFolderMutated?.invoke(parentId)
            }
        }
        val permit = tryAcquireAisPermit(AisOperation.CREATE_FOLDER) ?: return udpCreate()
        val beforeSnapshot = folderReconciler?.snapshotFolder(parentId)
        return try {
            val createdId = permit.ais.createFolder(parentId, name, folderType)
            recordAisSuccess(permit.isProbe)
            createdId
        } catch (e: CancellationException) {
            releaseProbeOnCancel(permit.isProbe)
            throw e
        } catch (e: Throwable) {
            when (classifyError(e)) {
                AisErrorKind.RESOURCE_ERROR -> {
                    recordReachableNonFault(permit.isProbe)
                    throw e
                }

                AisErrorKind.UNSUPPORTED_OPERATION -> {
                    recordOperationUnsupported(AisOperation.CREATE_FOLDER, permit.isProbe)
                    udpCreate()
                }

                AisErrorKind.CAPABILITY_GONE -> {
                    recordCapabilityGone(permit.isProbe)
                    udpCreate()
                }

                AisErrorKind.SERVICE_FAULT -> {
                    recordServiceFault(permit.isProbe)
                    val afterSnapshot = reconcileFolderAfterServiceFault(parentId, beforeSnapshot, e)
                    val existingFolder = findNewlyCreatedSubfolder(
                        parentId = parentId,
                        name = name,
                        folderType = folderType,
                        beforeSnapshot = beforeSnapshot!!,
                        afterSnapshot = afterSnapshot,
                    )
                    existingFolder?.id?.toString() ?: udpCreate()
                }

                AisErrorKind.PROPAGATE -> {
                    recordPropagatedError(e, permit.isProbe)
                    throw e
                }
            }
        }
    }

    suspend fun renameFolder(
        folderId: String,
        parentId: String,
        newName: String,
        folderType: Int = -1,
    ): String {
        mutationGate.requireRenameFolderAllowed(folderId)
        return withFallback(
            operation = AisOperation.RENAME_FOLDER,
            aisCall = { it.renameFolder(folderId, newName) },
            udpCall = {
                udpDataSource.renameFolder(folderId, parentId, newName, folderType).also {
                    val trimmedParentId = parentId.trim()
                    val parsedParentId = runCatching { UUID.fromString(trimmedParentId) }.getOrNull()
                    if (trimmedParentId.isNotEmpty() && parsedParentId != Messages.NULL_UUID) {
                        onUdpFolderMutated?.invoke(trimmedParentId)
                    }
                }
            },
        )
    }

    /**
     * Persists a server-synced category thumbnail (`thumbnail.asset_id`) via AISv3 `PATCH /category/{folderId}`.
     * Legacy UDP has no category thumbnail message, so when AISv3 is unavailable or unsupported on the grid
     * this returns `AisMutationResult(value = folderId, usedAis = false)` without throwing.
     */
    suspend fun updateCategoryThumbnail(
        folderId: String,
        thumbnailId: UUID?,
    ): AisMutationResult<String> {
        mutationGate.requireUpdateCategoryThumbnailAllowed(folderId)
        return withFallback(
            operation = AisOperation.UPDATE_CATEGORY_THUMBNAIL,
            aisCall = { it.updateCategoryThumbnailWithVersions(folderId, thumbnailId) },
            udpCall = {
                AisMutationResult(value = folderId, categoryVersions = emptyMap(), usedAis = false)
            },
        )
    }

    suspend fun deleteFolder(
        folderId: String,
        parentFolderId: String? = null,
    ): Boolean {
        mutationGate.requireDeleteFolderAllowed(folderId)
        return withFallback(
            operation = AisOperation.DELETE_FOLDER,
            onResourceError = { e -> if (e.statusCode == 404) true else throw e },
            aisCall = { it.deleteFolder(folderId) },
            udpCall = {
                udpDataSource.deleteFolder(folderId).also { deleted ->
                    if (deleted && parentFolderId != null) {
                        onUdpFolderMutated?.invoke(parentFolderId)
                    }
                }
            },
        )
    }

    /**
     * Deletes multiple folders with bounded concurrency (default [maxConcurrency] = 6),
     * honoring per-folder [mutationGate] checks, AISv3 recovery-probe gating, circuit-breaker
     * fallback, and UDP fallback while preserving per-folder partial-failure outcomes.
     */
    suspend fun deleteFolders(
        requests: List<FolderDeleteRequest>,
        maxConcurrency: Int = DEFAULT_BATCH_CONCURRENCY,
    ): List<FolderDeleteOutcome> {
        if (requests.isEmpty()) return emptyList()
        val concurrency = maxConcurrency.coerceAtLeast(1)
        val outcomes = arrayOfNulls<DeleteFolderInternalOutcome>(requests.size)
        val eligibleIndices = ArrayList<Int>(requests.size)

        for (idx in requests.indices) {
            try {
                mutationGate.requireDeleteFolderAllowed(requests[idx].folderId)
                eligibleIndices += idx
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                outcomes[idx] = DeleteFolderInternalOutcome.PropagateError(e)
            }
        }

        if (eligibleIndices.isNotEmpty()) {
            val initialPermit = tryAcquireAisPermit(AisOperation.DELETE_FOLDER)
            if (initialPermit == null) {
                for (idx in eligibleIndices) {
                    outcomes[idx] = DeleteFolderInternalOutcome.FallbackToUdp
                }
            } else {
                var startPos = 0
                if (initialPermit.isProbe) {
                    val firstIdx = eligibleIndices[0]
                    outcomes[firstIdx] = executeSingleAisFolderDelete(
                        ais = initialPermit.ais,
                        folderId = requests[firstIdx].folderId,
                        isProbe = true,
                    )
                    startPos = 1
                }

                if (startPos < eligibleIndices.size) {
                    val nextPos = AtomicInteger(startPos)
                    val workerCount = minOf(concurrency, eligibleIndices.size - startPos)
                    coroutineScope {
                        repeat(workerCount) {
                            launch {
                                while (true) {
                                    ensureActive()
                                    val pos = nextPos.getAndIncrement()
                                    if (pos >= eligibleIndices.size) break
                                    val idx = eligibleIndices[pos]
                                    val permit = tryAcquireAisPermit(AisOperation.DELETE_FOLDER)
                                    outcomes[idx] = if (permit == null) {
                                        DeleteFolderInternalOutcome.FallbackToUdp
                                    } else {
                                        executeSingleAisFolderDelete(
                                            ais = permit.ais,
                                            folderId = requests[idx].folderId,
                                            isProbe = permit.isProbe,
                                        )
                                    }
                                    yield()
                                }
                            }
                        }
                    }
                }
            }
        }

        return List(requests.size) { idx ->
            val req = requests[idx]
            when (val outcome = outcomes[idx] ?: DeleteFolderInternalOutcome.FallbackToUdp) {
                is DeleteFolderInternalOutcome.AisSuccess -> FolderDeleteOutcome(
                    folderId = req.folderId,
                    deleted = outcome.deleted,
                    error = null,
                    usedAis = true,
                )

                DeleteFolderInternalOutcome.FallbackToUdp -> try {
                    val deleted = udpDataSource.deleteFolder(req.folderId)
                    if (deleted && req.parentFolderId != null) {
                        onUdpFolderMutated?.invoke(req.parentFolderId)
                    }
                    FolderDeleteOutcome(
                        folderId = req.folderId,
                        deleted = deleted,
                        error = null,
                        usedAis = false,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    FolderDeleteOutcome(
                        folderId = req.folderId,
                        deleted = false,
                        error = e,
                        usedAis = false,
                    )
                }

                is DeleteFolderInternalOutcome.PropagateError -> FolderDeleteOutcome(
                    folderId = req.folderId,
                    deleted = false,
                    error = outcome.error,
                    usedAis = false,
                )
            }
        }
    }

    suspend fun purgeFolder(folderId: String): Boolean {
        mutationGate.requirePurgeFolderAllowed(folderId)
        return withFallback(
            operation = AisOperation.PURGE_FOLDER,
            aisCall = { it.purgeFolder(folderId) },
            udpCall = { udpDataSource.purgeFolder(folderId).also { if (it) onUdpFolderMutated?.invoke(folderId) } },
        )
    }

    suspend fun moveItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
        sourceParentFolderId: String? = null,
    ): String {
        mutationGate.requireMoveItemAllowed(itemId, sourceParentFolderId, targetFolderId)
        return withFallback(
            operation = AisOperation.MOVE_ITEM,
            aisCall = { it.moveItem(itemId, targetFolderId, newName) },
            udpCall = {
                udpDataSource.moveItem(itemId, targetFolderId, newName).also {
                    if (sourceParentFolderId != null && sourceParentFolderId != targetFolderId) {
                        onUdpFolderMutated?.invoke(sourceParentFolderId)
                    }
                    onUdpFolderMutated?.invoke(targetFolderId)
                }
            },
        )
    }

    suspend fun copyItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
        oldAgentId: UUID? = null,
        notifyFolderMutated: Boolean = true,
    ): String? {
        mutationGate.requireCopyItemAllowed(itemId, targetFolderId)
        return udpDataSource.copyItem(itemId, targetFolderId, newName, oldAgentId).also {
            if (notifyFolderMutated) {
                onUdpFolderMutated?.invoke(targetFolderId)
            }
        }
    }

    suspend fun renameItem(
        itemId: String,
        currentFolderId: String,
        newName: String,
    ): String {
        mutationGate.requireRenameItemAllowed(itemId, currentFolderId)
        return withFallback(
            operation = AisOperation.RENAME_ITEM,
            aisCall = { it.renameItem(itemId, newName) },
            udpCall = { udpDataSource.renameItem(itemId, currentFolderId, newName).also { onUdpFolderMutated?.invoke(currentFolderId) } },
        )
    }

    suspend fun updateItemProperties(
        updatedItem: InventoryItem,
        update: InventoryItemPropertiesUpdate,
    ): String = updateItemPropertiesWithVersions(updatedItem, update).value

    suspend fun updateItemPropertiesWithVersions(
        updatedItem: InventoryItem,
        update: InventoryItemPropertiesUpdate,
    ): AisMutationResult<String> {
        mutationGate.requireUpdateItemPropertiesAllowed(updatedItem, update)
        return withFallback(
            operation = AisOperation.UPDATE_ITEM_PROPERTIES,
            aisCall = { it.updateItemPropertiesWithVersions(updatedItem.id.toString(), update) },
            udpCall = {
                val id = udpDataSource.updateItemProperties(updatedItem)
                onUdpFolderMutated?.invoke(updatedItem.parentId.toString())
                AisMutationResult(value = id, categoryVersions = emptyMap(), usedAis = false)
            },
        )
    }

    suspend fun updateItemsPropertiesWithVersions(
        updates: List<Pair<InventoryItem, InventoryItemPropertiesUpdate>>,
        maxConcurrency: Int = 6,
    ): AisMutationResult<List<String>> {
        if (updates.isEmpty()) return AisMutationResult(emptyList())
        mutationGate.requireUpdateItemsPropertiesAllowed(updates)
        val concurrency = maxConcurrency.coerceAtLeast(1)

        // If AIS is unavailable, unsupported for UPDATE_ITEM_PROPERTIES, or circuit breaker is open, run directly over UDP.
        val initialPermit = tryAcquireAisPermit(AisOperation.UPDATE_ITEM_PROPERTIES)
            ?: return updateAllItemPropertiesOverUdp(updates)

        val outcomes = arrayOfNulls<UpdateItemPropertiesOutcome>(updates.size)
        var startIndex = 0

        if (initialPermit.isProbe) {
            val (firstItem, firstUpdate) = updates[0]
            outcomes[0] = executeSingleAisUpdateItemProperties(
                ais = initialPermit.ais,
                itemId = firstItem.id.toString(),
                update = firstUpdate,
                isProbe = true,
            )
            startIndex = 1
        }

        if (startIndex < updates.size) {
            val nextIndex = AtomicInteger(startIndex)
            val workerCount = minOf(concurrency, updates.size - startIndex)
            coroutineScope {
                repeat(workerCount) {
                    launch {
                        while (true) {
                            ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= updates.size) break
                            val permit = tryAcquireAisPermit(AisOperation.UPDATE_ITEM_PROPERTIES)
                            outcomes[idx] = if (permit == null) {
                                UpdateItemPropertiesOutcome.FallbackToUdp
                            } else {
                                val (updatedItem, update) = updates[idx]
                                executeSingleAisUpdateItemProperties(
                                    ais = permit.ais,
                                    itemId = updatedItem.id.toString(),
                                    update = update,
                                    isProbe = permit.isProbe,
                                )
                            }
                            yield()
                        }
                    }
                }
            }
        }

        val mergedVersions = LinkedHashMap<String, Int>()
        val finalValues = arrayOfNulls<String>(updates.size)
        var allUsedAis = true
        var firstPropagatedError: Throwable? = null
        val failedIndices = LinkedHashSet<Int>()

        for (idx in updates.indices) {
            when (val outcome = outcomes[idx] ?: UpdateItemPropertiesOutcome.FallbackToUdp) {
                is UpdateItemPropertiesOutcome.AisSuccess -> {
                    finalValues[idx] = outcome.result.value
                    mergeCategoryVersions(mergedVersions, outcome.result.updatedCategoryVersions)
                    if (!outcome.result.usedAis) {
                        allUsedAis = false
                    }
                }

                UpdateItemPropertiesOutcome.FallbackToUdp -> {
                    allUsedAis = false
                    val updatedItem = updates[idx].first
                    try {
                        val id = udpDataSource.updateItemProperties(updatedItem)
                        onUdpFolderMutated?.invoke(updatedItem.parentId.toString())
                        finalValues[idx] = id
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (firstPropagatedError == null) {
                            firstPropagatedError = e
                        }
                        failedIndices += idx
                    }
                }

                is UpdateItemPropertiesOutcome.PropagateError -> {
                    if (firstPropagatedError == null) {
                        firstPropagatedError = outcome.error
                    }
                    failedIndices += idx
                }
            }
        }

        firstPropagatedError?.let { error ->
            if (finalValues.any { it != null } || mergedVersions.isNotEmpty()) {
                throw PartialBatchUpdateItemPropertiesException(
                    partialResult = AisMutationResult(
                        value = finalValues.toList(),
                        categoryVersions = mergedVersions,
                        usedAis = allUsedAis,
                    ),
                    firstError = error,
                    failedIndices = failedIndices,
                )
            }
            throw error
        }

        return AisMutationResult(
            value = List(updates.size) { idx -> finalValues[idx]!! },
            categoryVersions = mergedVersions,
            usedAis = allUsedAis,
        )
    }

    /**
     * Persists a server-synced item thumbnail (`thumbnail.asset_id`) via AISv3 `PATCH /item/{itemId}`.
     * Legacy UDP `UpdateInventoryItem` has no thumbnail field, so when AISv3 is unavailable or unsupported
     * on the grid this returns `AisMutationResult(value = itemId, usedAis = false)` without sending UDP
     * or bumping local folder versions.
     */
    suspend fun updateItemThumbnail(
        itemId: String,
        thumbnailId: UUID?,
    ): AisMutationResult<String> {
        mutationGate.requireUpdateItemThumbnailAllowed(itemId)
        return withFallback(
            operation = AisOperation.UPDATE_ITEM_THUMBNAIL,
            aisCall = { it.updateItemThumbnailWithVersions(itemId, thumbnailId) },
            udpCall = {
                AisMutationResult(value = itemId, categoryVersions = emptyMap(), usedAis = false)
            },
        )
    }

    suspend fun deleteItem(itemId: String, parentFolderId: String? = null): Boolean = deleteItemWithVersions(itemId, parentFolderId).value

    suspend fun deleteItems(
        itemIds: List<String>,
        maxConcurrency: Int = 6,
        parentFolderId: String? = null,
    ): List<Boolean> = deleteItemsBatch(
        itemIds = itemIds,
        maxConcurrency = maxConcurrency,
        parentFolderId = parentFolderId,
    ) { ais, itemId ->
        AisMutationResult(value = ais.deleteItem(itemId), categoryVersions = emptyMap(), usedAis = true)
    }.value

    suspend fun deleteItemsWithVersions(
        itemIds: List<String>,
        maxConcurrency: Int = 6,
        parentFolderId: String? = null,
    ): AisMutationResult<List<Boolean>> = deleteItemsBatch(
        itemIds = itemIds,
        maxConcurrency = maxConcurrency,
        parentFolderId = parentFolderId,
    ) { ais, itemId ->
        ais.deleteItemWithVersions(itemId)
    }

    private suspend fun deleteItemsBatch(
        itemIds: List<String>,
        maxConcurrency: Int,
        parentFolderId: String?,
        aisDelete: suspend (AisOperations, String) -> AisMutationResult<Boolean>,
    ): AisMutationResult<List<Boolean>> {
        if (itemIds.isEmpty()) return AisMutationResult(emptyList())
        mutationGate.requireDeleteItemsAllowed(itemIds, parentFolderId)
        val concurrency = maxConcurrency.coerceAtLeast(1)

        // If AIS is unavailable, unsupported for DELETE_ITEM, or circuit breaker is open, run directly over UDP.
        val initialPermit = tryAcquireAisPermit(AisOperation.DELETE_ITEM)
            ?: return deleteAllOverUdp(itemIds, parentFolderId)

        val outcomes = arrayOfNulls<DeleteItemOutcome>(itemIds.size)
        var startIndex = 0

        if (initialPermit.isProbe) {
            outcomes[0] = executeSingleAisDelete(initialPermit.ais, itemIds[0], isProbe = true, aisDelete = aisDelete)
            startIndex = 1
        }

        if (startIndex < itemIds.size) {
            val nextIndex = AtomicInteger(startIndex)
            val workerCount = minOf(concurrency, itemIds.size - startIndex)
            coroutineScope {
                repeat(workerCount) {
                    launch {
                        while (true) {
                            ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= itemIds.size) break
                            val permit = tryAcquireAisPermit(AisOperation.DELETE_ITEM)
                            outcomes[idx] = if (permit == null) {
                                DeleteItemOutcome.FallbackToUdp
                            } else {
                                executeSingleAisDelete(
                                    permit.ais,
                                    itemIds[idx],
                                    isProbe = permit.isProbe,
                                    aisDelete = aisDelete,
                                )
                            }
                            yield()
                        }
                    }
                }
            }
        }

        val mergedVersions = LinkedHashMap<String, Int>()
        val finalValues = BooleanArray(itemIds.size)
        var allUsedAis = true
        var firstPropagatedError: Throwable? = null
        val failedIndices = LinkedHashSet<Int>()

        for (idx in itemIds.indices) {
            when (val outcome = outcomes[idx] ?: DeleteItemOutcome.FallbackToUdp) {
                is DeleteItemOutcome.AisSuccess -> {
                    finalValues[idx] = outcome.result.value
                    mergeCategoryVersions(mergedVersions, outcome.result.updatedCategoryVersions)
                    if (!outcome.result.usedAis) {
                        allUsedAis = false
                    }
                }

                DeleteItemOutcome.FallbackToUdp -> {
                    allUsedAis = false
                    try {
                        val deleted = udpDataSource.deleteItem(itemIds[idx])
                        if (deleted && parentFolderId != null) {
                            onUdpFolderMutated?.invoke(parentFolderId)
                        }
                        finalValues[idx] = deleted
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (firstPropagatedError == null) {
                            firstPropagatedError = e
                        }
                        failedIndices += idx
                    }
                }

                is DeleteItemOutcome.PropagateError -> {
                    if (firstPropagatedError == null) {
                        firstPropagatedError = outcome.error
                    }
                    failedIndices += idx
                }
            }
        }

        firstPropagatedError?.let { error ->
            if (finalValues.any { it } || mergedVersions.isNotEmpty()) {
                throw PartialBatchDeleteException(
                    partialResult = AisMutationResult(
                        value = finalValues.toList(),
                        categoryVersions = mergedVersions,
                        usedAis = allUsedAis,
                    ),
                    firstError = error,
                    failedIndices = failedIndices,
                )
            }
            throw error
        }

        return AisMutationResult(
            value = finalValues.toList(),
            categoryVersions = mergedVersions,
            usedAis = allUsedAis,
        )
    }

    suspend fun deleteItemWithVersions(itemId: String, parentFolderId: String? = null): AisMutationResult<Boolean> {
        mutationGate.requireDeleteItemAllowed(itemId, parentFolderId)
        return withFallback(
            operation = AisOperation.DELETE_ITEM,
            onResourceError = { e ->
                if (e.statusCode == 404) {
                    AisMutationResult(value = true, categoryVersions = emptyMap(), usedAis = true)
                } else {
                    throw e
                }
            },
            aisCall = { it.deleteItemWithVersions(itemId) },
            udpCall = {
                val deleted = udpDataSource.deleteItem(itemId)
                if (deleted && parentFolderId != null) onUdpFolderMutated?.invoke(parentFolderId)
                AisMutationResult(value = deleted, categoryVersions = emptyMap(), usedAis = false)
            },
        )
    }

    suspend fun createLink(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): String? = createLinkWithVersions(folderId, targetId, assetType, invType, name, description).value

    suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = createLinksInternal(
        folderId = folderId,
        links = links,
        aisCreateChunk = { ais, chunk ->
            AisMutationResult(
                value = ais.createLinks(folderId, chunk),
                categoryVersions = emptyMap(),
                usedAis = true,
            )
        },
    ).value

    suspend fun createLinksWithVersions(
        folderId: String,
        links: List<AisLinkRequest>,
    ): AisMutationResult<List<String?>> = createLinksInternal(
        folderId = folderId,
        links = links,
        aisCreateChunk = { ais, chunk -> ais.createLinksWithVersions(folderId, chunk) },
    )

    private suspend fun createLinksInternal(
        folderId: String,
        links: List<AisLinkRequest>,
        aisCreateChunk: suspend (AisOperations, List<AisLinkRequest>) -> AisMutationResult<List<String?>>,
    ): AisMutationResult<List<String?>> {
        if (links.isEmpty()) return AisMutationResult(emptyList())
        mutationGate.requireCreateLinksAllowed(folderId, links)

        val batchSize = (aisClient as? AisClient)?.maxLinksPerBatch ?: AisClient.MAX_LINKS_PER_BATCH
        val chunks = links.chunked(batchSize)
        val createdIds = ArrayList<String?>(links.size)
        val entryUsedAis = ArrayList<Boolean>(links.size)
        val knownCommittedIds = HashSet<UUID>()
        val mergedVersions = LinkedHashMap<String, Int>()
        var usedUdp = false
        var fallbackRemainingToUdp = false

        for (chunk in chunks) {
            if (fallbackRemainingToUdp) {
                usedUdp = true
                try {
                    createLinkChunkOverUdp(folderId, chunk, createdIds, entryUsedAis)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    throwCreateLinksError(e, createdIds, entryUsedAis, mergedVersions, usedUdp = true, totalSize = links.size)
                }
                continue
            }

            val permit = tryAcquireAisPermit(AisOperation.CREATE_LINK)
            if (permit == null) {
                usedUdp = true
                fallbackRemainingToUdp = true
                try {
                    createLinkChunkOverUdp(folderId, chunk, createdIds, entryUsedAis)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    throwCreateLinksError(e, createdIds, entryUsedAis, mergedVersions, usedUdp = true, totalSize = links.size)
                }
                continue
            }

            val beforeSnapshot = folderReconciler?.snapshotFolder(folderId)
            try {
                val chunkResult = aisCreateChunk(permit.ais, chunk)
                recordAisSuccess(permit.isProbe)
                createdIds.addAll(chunkResult.value)
                repeat(chunkResult.value.size) { entryUsedAis += true }
                recordCommittedUuidIds(chunkResult.value, knownCommittedIds)
                mergeCategoryVersions(mergedVersions, chunkResult.updatedCategoryVersions)
            } catch (e: CancellationException) {
                releaseProbeOnCancel(permit.isProbe)
                throw e
            } catch (e: Throwable) {
                when (classifyError(e)) {
                    AisErrorKind.UNSUPPORTED_OPERATION -> {
                        recordOperationUnsupported(AisOperation.CREATE_LINK, permit.isProbe)
                        usedUdp = true
                        fallbackRemainingToUdp = true
                        try {
                            createLinkChunkOverUdp(folderId, chunk, createdIds, entryUsedAis)
                        } catch (udpErr: CancellationException) {
                            throw udpErr
                        } catch (udpErr: Throwable) {
                            throwCreateLinksError(udpErr, createdIds, entryUsedAis, mergedVersions, usedUdp = true, totalSize = links.size)
                        }
                    }

                    AisErrorKind.CAPABILITY_GONE -> {
                        recordCapabilityGone(permit.isProbe)
                        usedUdp = true
                        fallbackRemainingToUdp = true
                        try {
                            createLinkChunkOverUdp(folderId, chunk, createdIds, entryUsedAis)
                        } catch (udpErr: CancellationException) {
                            throw udpErr
                        } catch (udpErr: Throwable) {
                            throwCreateLinksError(udpErr, createdIds, entryUsedAis, mergedVersions, usedUdp = true, totalSize = links.size)
                        }
                    }

                    AisErrorKind.SERVICE_FAULT -> {
                        recordServiceFault(permit.isProbe)
                        val afterSnapshot = try {
                            reconcileFolderAfterServiceFault(folderId, beforeSnapshot, e)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (reconcileErr: Throwable) {
                            throwCreateLinksError(reconcileErr, createdIds, entryUsedAis, mergedVersions, usedUdp = usedUdp, totalSize = links.size)
                        }
                        val matchedIds = matchNewlyCreatedLinks(
                            folderId = folderId,
                            requests = chunk,
                            beforeSnapshot = beforeSnapshot!!,
                            afterSnapshot = afterSnapshot,
                            previouslyCommittedIds = knownCommittedIds,
                        )
                        fallbackRemainingToUdp = true
                        for (index in chunk.indices) {
                            val committedId = matchedIds[index]
                            if (committedId != null) {
                                createdIds += committedId.toString()
                                entryUsedAis += true
                                knownCommittedIds += committedId
                            } else {
                                usedUdp = true
                                try {
                                    val req = chunk[index]
                                    val linkId = udpDataSource.linkItem(
                                        folderId = folderId,
                                        targetId = req.targetId,
                                        assetType = req.assetType,
                                        invType = req.invType,
                                        name = req.name,
                                        description = req.description,
                                    )
                                    onUdpFolderMutated?.invoke(folderId)
                                    createdIds += linkId
                                    entryUsedAis += false
                                    recordCommittedUuidIds(listOf(linkId), knownCommittedIds)
                                } catch (udpErr: CancellationException) {
                                    throw udpErr
                                } catch (udpErr: Throwable) {
                                    throwCreateLinksError(udpErr, createdIds, entryUsedAis, mergedVersions, usedUdp = true, totalSize = links.size)
                                }
                            }
                        }
                    }

                    AisErrorKind.RESOURCE_ERROR -> {
                        if (e is AisHttpException && e.statusCode == 404) {
                            val afterSnapshot = if (e.afterTransientFault) {
                                recordServiceFault(permit.isProbe)
                                try {
                                    reconcileFolderAfterServiceFault(folderId, beforeSnapshot, e)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (reconcileErr: Throwable) {
                                    throwCreateLinksError(
                                        reconcileErr,
                                        createdIds,
                                        entryUsedAis,
                                        mergedVersions,
                                        usedUdp = usedUdp,
                                        totalSize = links.size,
                                    )
                                }
                            } else {
                                try {
                                    reconcileFolderBestEffort(folderId, beforeSnapshot)
                                } catch (ce: CancellationException) {
                                    releaseProbeOnCancel(permit.isProbe)
                                    throw ce
                                }
                            }
                            val matchedIds: List<UUID?> = if (afterSnapshot != null && beforeSnapshot != null) {
                                matchNewlyCreatedLinks(
                                    folderId = folderId,
                                    requests = chunk,
                                    beforeSnapshot = beforeSnapshot,
                                    afterSnapshot = afterSnapshot,
                                    previouslyCommittedIds = knownCommittedIds,
                                )
                            } else {
                                List(chunk.size) { null }
                            }
                            var udpAttemptedInChunk = false
                            var udpConfirmedAny = false
                            for (index in chunk.indices) {
                                val committedId = matchedIds[index]
                                if (committedId != null) {
                                    createdIds += committedId.toString()
                                    entryUsedAis += true
                                    knownCommittedIds += committedId
                                } else {
                                    udpAttemptedInChunk = true
                                    usedUdp = true
                                    try {
                                        val req = chunk[index]
                                        val linkId = udpDataSource.linkItem(
                                            folderId = folderId,
                                            targetId = req.targetId,
                                            assetType = req.assetType,
                                            invType = req.invType,
                                            name = req.name,
                                            description = req.description,
                                        )
                                        onUdpFolderMutated?.invoke(folderId)
                                        if (!linkId.isNullOrBlank()) {
                                            udpConfirmedAny = true
                                        }
                                        createdIds += linkId
                                        entryUsedAis += false
                                        recordCommittedUuidIds(listOf(linkId), knownCommittedIds)
                                    } catch (udpErr: CancellationException) {
                                        if (!e.afterTransientFault) {
                                            releaseProbeOnCancel(permit.isProbe)
                                        }
                                        throw udpErr
                                    } catch (udpErr: Throwable) {
                                        if (udpErr !== e) {
                                            udpErr.addSuppressed(e)
                                        }
                                        if (!e.afterTransientFault) {
                                            recordReachableNonFault(permit.isProbe)
                                        }
                                        throwCreateLinksError(
                                            udpErr,
                                            createdIds,
                                            entryUsedAis,
                                            mergedVersions,
                                            usedUdp = true,
                                            totalSize = links.size,
                                        )
                                    }
                                }
                            }
                            if (udpAttemptedInChunk) {
                                fallbackRemainingToUdp = true
                            }
                            if (!e.afterTransientFault) {
                                if (udpConfirmedAny) {
                                    recordCapabilityGone(permit.isProbe)
                                } else {
                                    recordReachableNonFault(permit.isProbe)
                                }
                            } else if (udpConfirmedAny) {
                                recordCapabilityGone(isProbe = false)
                            }
                        } else {
                            recordReachableNonFault(permit.isProbe)
                            throwCreateLinksError(e, createdIds, entryUsedAis, mergedVersions, usedUdp = usedUdp, totalSize = links.size)
                        }
                    }

                    AisErrorKind.PROPAGATE -> {
                        recordPropagatedError(e, permit.isProbe)
                        throwCreateLinksError(e, createdIds, entryUsedAis, mergedVersions, usedUdp = usedUdp, totalSize = links.size)
                    }
                }
            }
        }

        return AisMutationResult(
            value = createdIds,
            categoryVersions = mergedVersions,
            usedAis = !usedUdp,
            entryUsedAis = entryUsedAis,
        )
    }

    suspend fun createLinkWithVersions(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): AisMutationResult<String?> {
        mutationGate.requireCreateLinkAllowed(folderId, targetId)
        val udpLink: suspend () -> AisMutationResult<String?> = {
            val created = udpDataSource.linkItem(folderId, targetId, assetType, invType, name, description)
            onUdpFolderMutated?.invoke(folderId)
            AisMutationResult(
                value = created,
                categoryVersions = emptyMap(),
                usedAis = false,
            )
        }
        val permit = tryAcquireAisPermit(AisOperation.CREATE_LINK) ?: return udpLink()
        val beforeSnapshot = folderReconciler?.snapshotFolder(folderId)
        return try {
            val res = permit.ais.createLinkWithVersions(folderId, targetId, assetType, invType, name, description)
            recordAisSuccess(permit.isProbe)
            AisMutationResult(value = res.value, categoryVersions = res.categoryVersions, usedAis = res.usedAis)
        } catch (e: CancellationException) {
            releaseProbeOnCancel(permit.isProbe)
            throw e
        } catch (e: Throwable) {
            when (classifyError(e)) {
                AisErrorKind.RESOURCE_ERROR -> {
                    if (e is AisHttpException && e.statusCode == 404) {
                        val afterSnapshot = if (e.afterTransientFault) {
                            recordServiceFault(permit.isProbe)
                            reconcileFolderAfterServiceFault(folderId, beforeSnapshot, e)
                        } else {
                            try {
                                reconcileFolderBestEffort(folderId, beforeSnapshot)
                            } catch (ce: CancellationException) {
                                releaseProbeOnCancel(permit.isProbe)
                                throw ce
                            }
                        }
                        val matchedId = if (afterSnapshot != null && beforeSnapshot != null) {
                            matchNewlyCreatedLinks(
                                folderId = folderId,
                                requests = listOf(
                                    AisLinkRequest(
                                        targetId = targetId,
                                        assetType = assetType,
                                        invType = invType,
                                        name = name,
                                        description = description,
                                    ),
                                ),
                                beforeSnapshot = beforeSnapshot,
                                afterSnapshot = afterSnapshot,
                                previouslyCommittedIds = emptySet(),
                            ).firstOrNull()
                        } else {
                            null
                        }
                        if (matchedId != null) {
                            if (!e.afterTransientFault) {
                                recordReachableNonFault(permit.isProbe)
                            }
                            AisMutationResult(
                                value = matchedId.toString(),
                                categoryVersions = emptyMap(),
                                usedAis = true,
                            )
                        } else {
                            val udpResult = try {
                                udpLink()
                            } catch (ce: CancellationException) {
                                if (!e.afterTransientFault) {
                                    releaseProbeOnCancel(permit.isProbe)
                                }
                                throw ce
                            } catch (udpErr: Throwable) {
                                if (udpErr !== e) {
                                    udpErr.addSuppressed(e)
                                }
                                if (!e.afterTransientFault) {
                                    recordReachableNonFault(permit.isProbe)
                                }
                                throw udpErr
                            }
                            if (!e.afterTransientFault) {
                                if (!udpResult.value.isNullOrBlank()) {
                                    recordCapabilityGone(permit.isProbe)
                                } else {
                                    recordReachableNonFault(permit.isProbe)
                                }
                            } else if (!udpResult.value.isNullOrBlank()) {
                                recordCapabilityGone(isProbe = false)
                            }
                            udpResult
                        }
                    } else {
                        recordReachableNonFault(permit.isProbe)
                        throw e
                    }
                }

                AisErrorKind.UNSUPPORTED_OPERATION -> {
                    recordOperationUnsupported(AisOperation.CREATE_LINK, permit.isProbe)
                    udpLink()
                }

                AisErrorKind.CAPABILITY_GONE -> {
                    recordCapabilityGone(permit.isProbe)
                    udpLink()
                }

                AisErrorKind.SERVICE_FAULT -> {
                    recordServiceFault(permit.isProbe)
                    val afterSnapshot = reconcileFolderAfterServiceFault(folderId, beforeSnapshot, e)
                    val matchedId = matchNewlyCreatedLinks(
                        folderId = folderId,
                        requests = listOf(
                            AisLinkRequest(
                                targetId = targetId,
                                assetType = assetType,
                                invType = invType,
                                name = name,
                                description = description,
                            ),
                        ),
                        beforeSnapshot = beforeSnapshot!!,
                        afterSnapshot = afterSnapshot,
                        previouslyCommittedIds = emptySet(),
                    ).firstOrNull()
                    if (matchedId != null) {
                        AisMutationResult(
                            value = matchedId.toString(),
                            categoryVersions = emptyMap(),
                            usedAis = true,
                        )
                    } else {
                        udpLink()
                    }
                }

                AisErrorKind.PROPAGATE -> {
                    recordPropagatedError(e, permit.isProbe)
                    throw e
                }
            }
        }
    }

    private suspend fun executeSingleAisUpdateItemProperties(
        ais: AisOperations,
        itemId: String,
        update: InventoryItemPropertiesUpdate,
        isProbe: Boolean,
    ): UpdateItemPropertiesOutcome = try {
        val result = ais.updateItemPropertiesWithVersions(itemId, update)
        recordAisSuccess(isProbe)
        UpdateItemPropertiesOutcome.AisSuccess(result)
    } catch (e: CancellationException) {
        releaseProbeOnCancel(isProbe)
        throw e
    } catch (e: Throwable) {
        when (classifyError(e)) {
            AisErrorKind.RESOURCE_ERROR -> {
                recordReachableNonFault(isProbe)
                UpdateItemPropertiesOutcome.PropagateError(e)
            }

            AisErrorKind.UNSUPPORTED_OPERATION -> {
                recordOperationUnsupported(AisOperation.UPDATE_ITEM_PROPERTIES, isProbe)
                UpdateItemPropertiesOutcome.FallbackToUdp
            }

            AisErrorKind.CAPABILITY_GONE -> {
                recordCapabilityGone(isProbe)
                UpdateItemPropertiesOutcome.FallbackToUdp
            }

            AisErrorKind.SERVICE_FAULT -> {
                recordServiceFault(isProbe)
                UpdateItemPropertiesOutcome.FallbackToUdp
            }

            AisErrorKind.PROPAGATE -> {
                recordPropagatedError(e, isProbe)
                UpdateItemPropertiesOutcome.PropagateError(e)
            }
        }
    }

    private fun updateAllItemPropertiesOverUdp(
        updates: List<Pair<InventoryItem, InventoryItemPropertiesUpdate>>,
    ): AisMutationResult<List<String>> {
        val finalValues = arrayOfNulls<String>(updates.size)
        var firstError: Throwable? = null
        val failedIndices = LinkedHashSet<Int>()

        for (idx in updates.indices) {
            val updatedItem = updates[idx].first
            try {
                val id = udpDataSource.updateItemProperties(updatedItem)
                onUdpFolderMutated?.invoke(updatedItem.parentId.toString())
                finalValues[idx] = id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (firstError == null) {
                    firstError = e
                }
                failedIndices += idx
            }
        }

        firstError?.let { error ->
            if (finalValues.any { it != null }) {
                throw PartialBatchUpdateItemPropertiesException(
                    partialResult = AisMutationResult(
                        value = finalValues.toList(),
                        categoryVersions = emptyMap(),
                        usedAis = false,
                    ),
                    firstError = error,
                    failedIndices = failedIndices,
                )
            }
            throw error
        }

        return AisMutationResult(
            value = List(updates.size) { idx -> finalValues[idx]!! },
            categoryVersions = emptyMap(),
            usedAis = false,
        )
    }

    private suspend fun executeSingleAisFolderDelete(
        ais: AisOperations,
        folderId: String,
        isProbe: Boolean,
    ): DeleteFolderInternalOutcome = try {
        val deleted = ais.deleteFolder(folderId)
        recordAisSuccess(isProbe)
        DeleteFolderInternalOutcome.AisSuccess(deleted)
    } catch (e: CancellationException) {
        releaseProbeOnCancel(isProbe)
        throw e
    } catch (e: Throwable) {
        when (classifyError(e)) {
            AisErrorKind.RESOURCE_ERROR -> {
                recordReachableNonFault(isProbe)
                if (e is AisHttpException && e.statusCode == 404) {
                    DeleteFolderInternalOutcome.AisSuccess(true)
                } else {
                    DeleteFolderInternalOutcome.PropagateError(e)
                }
            }

            AisErrorKind.UNSUPPORTED_OPERATION -> {
                recordOperationUnsupported(AisOperation.DELETE_FOLDER, isProbe)
                DeleteFolderInternalOutcome.FallbackToUdp
            }

            AisErrorKind.CAPABILITY_GONE -> {
                recordCapabilityGone(isProbe)
                DeleteFolderInternalOutcome.FallbackToUdp
            }

            AisErrorKind.SERVICE_FAULT -> {
                recordServiceFault(isProbe)
                DeleteFolderInternalOutcome.FallbackToUdp
            }

            AisErrorKind.PROPAGATE -> {
                recordPropagatedError(e, isProbe)
                DeleteFolderInternalOutcome.PropagateError(e)
            }
        }
    }

    private suspend fun executeSingleAisDelete(
        ais: AisOperations,
        itemId: String,
        isProbe: Boolean,
        aisDelete: suspend (AisOperations, String) -> AisMutationResult<Boolean>,
    ): DeleteItemOutcome = try {
        val result = aisDelete(ais, itemId)
        recordAisSuccess(isProbe)
        DeleteItemOutcome.AisSuccess(result)
    } catch (e: CancellationException) {
        releaseProbeOnCancel(isProbe)
        throw e
    } catch (e: Throwable) {
        when (classifyError(e)) {
            AisErrorKind.RESOURCE_ERROR -> {
                recordReachableNonFault(isProbe)
                if (e is AisHttpException && e.statusCode == 404) {
                    DeleteItemOutcome.AisSuccess(
                        AisMutationResult(value = true, categoryVersions = emptyMap(), usedAis = true),
                    )
                } else {
                    DeleteItemOutcome.PropagateError(e)
                }
            }

            AisErrorKind.UNSUPPORTED_OPERATION -> {
                recordOperationUnsupported(AisOperation.DELETE_ITEM, isProbe)
                DeleteItemOutcome.FallbackToUdp
            }

            AisErrorKind.CAPABILITY_GONE -> {
                recordCapabilityGone(isProbe)
                DeleteItemOutcome.FallbackToUdp
            }

            AisErrorKind.SERVICE_FAULT -> {
                recordServiceFault(isProbe)
                DeleteItemOutcome.FallbackToUdp
            }

            AisErrorKind.PROPAGATE -> {
                recordPropagatedError(e, isProbe)
                DeleteItemOutcome.PropagateError(e)
            }
        }
    }

    private fun deleteAllOverUdp(
        itemIds: List<String>,
        parentFolderId: String?,
    ): AisMutationResult<List<Boolean>> {
        val finalValues = BooleanArray(itemIds.size)
        var firstError: Throwable? = null
        val failedIndices = LinkedHashSet<Int>()

        for (idx in itemIds.indices) {
            try {
                val deleted = udpDataSource.deleteItem(itemIds[idx])
                if (deleted && parentFolderId != null) {
                    onUdpFolderMutated?.invoke(parentFolderId)
                }
                finalValues[idx] = deleted
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (firstError == null) {
                    firstError = e
                }
                failedIndices += idx
            }
        }

        firstError?.let { error ->
            if (finalValues.any { it }) {
                throw PartialBatchDeleteException(
                    partialResult = AisMutationResult(
                        value = finalValues.toList(),
                        categoryVersions = emptyMap(),
                        usedAis = false,
                    ),
                    firstError = error,
                    failedIndices = failedIndices,
                )
            }
            throw error
        }

        return AisMutationResult(
            value = finalValues.toList(),
            categoryVersions = emptyMap(),
            usedAis = false,
        )
    }

    private suspend fun reconcileFolderAfterServiceFault(
        folderId: String,
        beforeSnapshot: FolderReconciliationSnapshot?,
        originalError: Throwable,
    ): FolderReconciliationSnapshot {
        val reconciler = folderReconciler ?: throw originalError
        if (beforeSnapshot == null) throw originalError
        val refreshed = try {
            reconciler.refreshFolder(folderId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (reconcileErr: Throwable) {
            originalError.addSuppressed(reconcileErr)
            throw originalError
        }
        return refreshed ?: throw originalError
    }

    private suspend fun reconcileFolderBestEffort(
        folderId: String,
        beforeSnapshot: FolderReconciliationSnapshot?,
    ): FolderReconciliationSnapshot? {
        val reconciler = folderReconciler ?: return null
        if (beforeSnapshot == null) return null
        return try {
            reconciler.refreshFolder(folderId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun findNewlyCreatedSubfolder(
        parentId: String,
        name: String,
        folderType: Int,
        beforeSnapshot: FolderReconciliationSnapshot,
        afterSnapshot: FolderReconciliationSnapshot,
    ): InventoryFolder? {
        val beforeFolderIds = beforeSnapshot.folders.mapTo(HashSet()) { it.id }
        return afterSnapshot.folders.firstOrNull { candidate ->
            candidate.id != Messages.NULL_UUID &&
                candidate.id !in beforeFolderIds &&
                !candidate.id.toString().equals(parentId, ignoreCase = true) &&
                candidate.name == name &&
                candidate.typeDefault == folderType
        }
    }

    private fun matchNewlyCreatedLinks(
        folderId: String,
        requests: List<AisLinkRequest>,
        beforeSnapshot: FolderReconciliationSnapshot,
        afterSnapshot: FolderReconciliationSnapshot,
        previouslyCommittedIds: Set<UUID>,
    ): List<UUID?> {
        val excludedIds = beforeSnapshot.items.mapTo(HashSet()) { it.id }
        excludedIds += previouslyCommittedIds
        val matchedIds = HashSet<UUID>()
        return requests.map { req ->
            val candidates = afterSnapshot.items.filter { candidate ->
                candidate.id != Messages.NULL_UUID &&
                    candidate.id !in excludedIds &&
                    candidate.id !in matchedIds &&
                    !candidate.id.toString().equals(req.targetId, ignoreCase = true) &&
                    !candidate.id.toString().equals(folderId, ignoreCase = true) &&
                    candidate.assetType == req.assetType &&
                    candidate.assetId?.toString()?.equals(req.targetId, ignoreCase = true) == true
            }
            val matched = candidates.firstOrNull { it.name.equals(req.name, ignoreCase = true) }
                ?: candidates.firstOrNull()
            if (matched != null) {
                matchedIds += matched.id
            }
            matched?.id
        }
    }

    private fun recordCommittedUuidIds(
        ids: List<String?>,
        target: MutableSet<UUID>,
    ) {
        for (raw in ids) {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) continue
            val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull() ?: continue
            if (parsed != Messages.NULL_UUID) {
                target += parsed
            }
        }
    }

    private suspend fun createLinkChunkOverUdp(
        folderId: String,
        chunk: List<AisLinkRequest>,
        createdIds: MutableList<String?>,
        entryUsedAis: MutableList<Boolean>,
    ) {
        for (req in chunk) {
            val linkId = udpDataSource.linkItem(
                folderId = folderId,
                targetId = req.targetId,
                assetType = req.assetType,
                invType = req.invType,
                name = req.name,
                description = req.description,
            )
            onUdpFolderMutated?.invoke(folderId)
            createdIds += linkId
            entryUsedAis += false
        }
    }

    private fun mergeCategoryVersions(
        target: MutableMap<String, Int>,
        incoming: Map<String, Int>,
    ) {
        for ((catId, ver) in incoming) {
            val existing = target[catId]
            if (existing == null || ver > existing) {
                target[catId] = ver
            }
        }
    }

    private fun throwCreateLinksError(
        error: Throwable,
        createdIds: List<String?>,
        entryUsedAis: List<Boolean>,
        mergedVersions: Map<String, Int>,
        usedUdp: Boolean,
        totalSize: Int,
    ): Nothing {
        if (createdIds.isNotEmpty() || mergedVersions.isNotEmpty()) {
            val failedIndices = (createdIds.size until totalSize).toSet()
            throw PartialBatchCreateLinksException(
                partialResult = AisMutationResult(
                    value = createdIds.toList(),
                    categoryVersions = LinkedHashMap(mergedVersions),
                    usedAis = !usedUdp,
                    entryUsedAis = entryUsedAis.toList(),
                ),
                firstError = error,
                failedIndices = failedIndices,
            )
        }
        throw error
    }

    private fun classifyError(error: Throwable): AisErrorKind = when (error) {
        is AisCapabilityUnavailableException -> AisErrorKind.UNSUPPORTED_OPERATION

        is AisHttpException -> when (error.statusCode) {
            400, 404 -> AisErrorKind.RESOURCE_ERROR
            405, 501, 415 -> AisErrorKind.UNSUPPORTED_OPERATION
            410 -> AisErrorKind.CAPABILITY_GONE
            408, 429, in 500..599 -> AisErrorKind.SERVICE_FAULT
            else -> AisErrorKind.PROPAGATE
        }

        is IOException -> AisErrorKind.SERVICE_FAULT

        else -> AisErrorKind.PROPAGATE
    }

    private fun isBreakerOpenLocked(nowMs: Long): Boolean = breakerState == BreakerState.OPEN && (nowMs - openedAtMs) < cooldownMs

    private fun tryAcquireAisPermit(operation: AisOperation): AisAttemptPermit? {
        val ais = aisClient ?: return null
        return synchronized(breakerLock) {
            if (operation in unsupportedOperations) {
                return@synchronized null
            }
            val nowMs = clockMs()
            when (breakerState) {
                BreakerState.CLOSED -> AisAttemptPermit(ais, isProbe = false)

                BreakerState.OPEN -> {
                    if (nowMs - openedAtMs < cooldownMs) {
                        null
                    } else if (probeInFlight) {
                        null
                    } else {
                        probeInFlight = true
                        AisAttemptPermit(ais, isProbe = true)
                    }
                }
            }
        }
    }

    private fun recordAisSuccess(isProbe: Boolean) {
        synchronized(breakerLock) {
            // A request admitted before a concurrent failure opened the breaker
            // may finish successfully later. Only the designated recovery probe
            // may close OPEN; otherwise an old 200 bypasses the cooldown.
            if (breakerState == BreakerState.OPEN && !isProbe) return
            breakerState = BreakerState.CLOSED
            consecutiveServiceFaults = 0
            openedAtMs = 0L
            if (isProbe) {
                probeInFlight = false
            }
        }
    }

    private fun recordReachableNonFault(isProbe: Boolean) {
        synchronized(breakerLock) {
            consecutiveServiceFaults = 0
            if (isProbe) {
                breakerState = BreakerState.CLOSED
                openedAtMs = 0L
                probeInFlight = false
            }
        }
    }

    private fun recordPropagatedError(error: Throwable, isProbe: Boolean) {
        if (error is AisHttpException) {
            recordReachableNonFault(isProbe)
        } else {
            releaseProbeOnCancel(isProbe)
        }
    }

    private fun recordOperationUnsupported(operation: AisOperation, isProbe: Boolean) {
        synchronized(breakerLock) {
            val _ = unsupportedOperations.add(operation)
            consecutiveServiceFaults = 0
            if (isProbe) {
                breakerState = BreakerState.CLOSED
                openedAtMs = 0L
                probeInFlight = false
            }
        }
    }

    private fun recordCapabilityGone(isProbe: Boolean) {
        synchronized(breakerLock) {
            breakerState = BreakerState.OPEN
            openedAtMs = clockMs()
            consecutiveServiceFaults = failureThreshold
            if (isProbe || probeInFlight) {
                probeInFlight = false
            }
        }
    }

    private fun recordServiceFault(isProbe: Boolean) {
        synchronized(breakerLock) {
            if (isProbe) {
                probeInFlight = false
                breakerState = BreakerState.OPEN
                openedAtMs = clockMs()
                consecutiveServiceFaults = failureThreshold
            } else {
                consecutiveServiceFaults++
                if (consecutiveServiceFaults >= failureThreshold) {
                    breakerState = BreakerState.OPEN
                    openedAtMs = clockMs()
                }
            }
        }
    }

    private fun releaseProbeOnCancel(isProbe: Boolean) {
        if (!isProbe) return
        synchronized(breakerLock) {
            probeInFlight = false
        }
    }

    private suspend inline fun <T> withFallback(
        operation: AisOperation,
        onResourceError: (AisHttpException) -> T = { throw it },
        aisCall: (AisOperations) -> T,
        udpCall: () -> T,
    ): T {
        val permit = tryAcquireAisPermit(operation) ?: return udpCall()
        return try {
            val result = aisCall(permit.ais)
            recordAisSuccess(permit.isProbe)
            result
        } catch (e: CancellationException) {
            releaseProbeOnCancel(permit.isProbe)
            throw e
        } catch (e: Throwable) {
            when (classifyError(e)) {
                AisErrorKind.RESOURCE_ERROR -> {
                    recordReachableNonFault(permit.isProbe)
                    onResourceError(e as AisHttpException)
                }

                AisErrorKind.UNSUPPORTED_OPERATION -> {
                    recordOperationUnsupported(operation, permit.isProbe)
                    udpCall()
                }

                AisErrorKind.CAPABILITY_GONE -> {
                    recordCapabilityGone(permit.isProbe)
                    udpCall()
                }

                AisErrorKind.SERVICE_FAULT -> {
                    recordServiceFault(permit.isProbe)
                    udpCall()
                }

                AisErrorKind.PROPAGATE -> {
                    recordPropagatedError(e, permit.isProbe)
                    throw e
                }
            }
        }
    }

    companion object {
        const val DEFAULT_FAILURE_THRESHOLD = 3
        const val DEFAULT_COOLDOWN_MS = 30_000L
        const val DEFAULT_BATCH_CONCURRENCY = 6
    }
}

package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionInventoryEvictionGuardHandler(
    private val session: ViewerSession,
) {
    fun releaseSubtreePrefetchPinsAndEvict(scopePins: MutableSet<UUID>) {
        with(session) {
            if (scopePins.isEmpty()) return
            var evictedCount = 0
            updateInventoryState(folderIndexMaintained = true) { st, index ->
                for (fid in scopePins) {
                    val count = activeSubtreePrefetchPinCounts[fid] ?: continue
                    if (count <= 1) {
                        val _ = activeSubtreePrefetchPinCounts.remove(fid)
                    } else {
                        activeSubtreePrefetchPinCounts[fid] = count - 1
                    }
                }
                scopePins.clear()
                if (index.size > inventoryMaxLoadedItems || st.loaded.size > inventoryMaxLoadedFolders) {
                    val (evictedState, evicted) = evictColdFoldersLocked(
                        st = st,
                        index = index,
                        targetMaxItems = inventoryMaxLoadedItems,
                        targetMaxFolders = inventoryMaxLoadedFolders,
                        extraProtectedIds = emptySet(),
                    )
                    evictedCount = evicted
                    evictedState
                } else {
                    st
                }
            }
            if (evictedCount > 0) {
                val snap = _inventory.value
                val prevProgress = _inventoryCrawlProgress.value
                _inventoryCrawlProgress.value = prevProgress.copy(
                    loadedFolders = snap.loadedPersonalFolderCount(),
                    totalFolders = snap.personalFolderCount(),
                    indexedItems = currentIndexedItemCount(snap),
                )
            }
        }
    }

    fun evictColdFoldersLocked(
        st: InventoryState,
        index: HashMap<UUID, UUID>,
        targetMaxItems: Int,
        targetMaxFolders: Int,
        extraProtectedIds: Set<UUID>,
    ): Pair<InventoryState, Int> {
        with(session) {
            if (index.size <= targetMaxItems && st.loaded.size <= targetMaxFolders) {
                return st to 0
            }
            val evictedFolders = LinkedHashSet<UUID>()
            var remainingLoaded = st.loaded.size

            fun isProtected(fid: UUID): Boolean {
                if (fid in extraProtectedIds) return true
                if (fid in activeSubtreePrefetchPinCounts) return true
                if (activeInventoryPath.isNotEmpty()) {
                    if (fid in activeInventoryPath) return true
                } else if (fid == lastOpenedFolderId) {
                    return true
                }
                if (inFlightFolderFetches.containsKey(fid)) return true
                return !st.isLibraryFolder(fid) && isEssentialPinnedFolder(st.folders[fid])
            }

            fun tryEvict(fid: UUID): Boolean {
                if (index.size <= targetMaxItems && remainingLoaded <= targetMaxFolders) return false
                if (fid in evictedFolders || isProtected(fid)) return true
                val wasLoaded = fid in st.loaded
                val folderItems = st.items[fid]
                if (!wasLoaded && folderItems == null) return true
                val _ = evictedFolders.add(fid)
                if (wasLoaded) remainingLoaded--
                folderItems?.forEach { item ->
                    if (index[item.id] == fid) {
                        val _ = index.remove(item.id)
                    }
                }
                return index.size > targetMaxItems || remainingLoaded > targetMaxFolders
            }

            val orderedSnapshot = ArrayList<UUID>(folderAccessOrder)
            for (fid in orderedSnapshot) {
                if (!tryEvict(fid)) break
            }
            if (index.size > targetMaxItems || remainingLoaded > targetMaxFolders) {
                for (fid in st.loaded) {
                    if (!tryEvict(fid)) break
                }
            }
            if (evictedFolders.isEmpty()) {
                return st to 0
            }
            for (fid in evictedFolders) {
                val _ = folderAccessOrder.remove(fid)
            }
            val nextItems = LinkedHashMap<UUID, List<InventoryItem>>(st.items.size).apply {
                putAll(st.items)
                for (fid in evictedFolders) {
                    val _ = remove(fid)
                }
            }
            val nextLoaded = LinkedHashSet<UUID>(st.loaded.size).apply {
                addAll(st.loaded)
                val _ = removeAll(evictedFolders)
            }
            return st.copyWithFolderItemsDelta(
                items = nextItems,
                loaded = nextLoaded,
                removedFolderIds = evictedFolders,
            ) to evictedFolders.size
        }
    }

    fun updateInventoryState(
        folderIndexMaintained: Boolean = false,
        transform: (InventoryState, HashMap<UUID, UUID>) -> InventoryState,
    ) {
        with(session) {
            var changed = false
            synchronized(inventoryLock) {
                val prev = _inventory.value
                val transformed = transform(prev, itemParentIndex)
                if (transformed !== prev) {
                    var next = transformed
                    if (next.items === prev.items) {
                        if (next.landmarkIndexIfInitialized() == null) {
                            prev.landmarkIndexIfInitialized()?.let { next = next.withLandmarkIndex(it) }
                        }
                        if (next.itemIndexIfInitialized() == null) {
                            prev.itemIndexIfInitialized()?.let { next = next.withItemIndex(it) }
                        }
                    }
                    if (next.folderIndexIfInitialized() == null && next.libraryRootId == prev.libraryRootId) {
                        val prevFolderIndex = prev.folderIndexIfInitialized()
                        if (prevFolderIndex != null) {
                            if (next.folders === prev.folders && next.loaded === prev.loaded) {
                                next = next.withFolderIndex(prevFolderIndex)
                            } else if (next.folders === prev.folders) {
                                next = next.withFolderIndex(
                                    prevFolderIndex.applyLoadedDelta(
                                        folders = next.folders,
                                        prevLoaded = prev.loaded,
                                        nextLoaded = next.loaded,
                                    ),
                                )
                            }
                        }
                    }
                    if (!folderIndexMaintained && next.folders !== prev.folders) {
                        folderIndexDirty = true
                        folderSkeletonVersion++
                    }
                    _inventory.value = next
                    changed = true
                }
            }
            if (changed) {
                publishDerivedLandmarks()
                publishDerivedOutfitsSnapshot()
            }
        }
    }

    fun ensureFolderChildrenIndexLocked(folders: Map<UUID, InventoryFolder>) {
        with(session) {
            if (!folderIndexDirty) return
            folderChildrenIndex.clear()
            folderParentIndex.clear()
            for (folder in folders.values) {
                val parentId = folder.parentId ?: continue
                if (parentId == folder.id) continue
                folderParentIndex[folder.id] = parentId
                folderChildrenIndex.getOrPut(parentId) { LinkedHashSet() }.add(folder.id)
            }
            folderIndexDirty = false
        }
    }

    fun collectSubtreeFolderIdsLocked(
        rootId: UUID,
        out: MutableSet<UUID>,
        protectedIds: Set<UUID> = emptySet(),
    ) {
        with(session) {
            if (rootId in protectedIds) return
            val queue = ArrayDeque<UUID>()
            queue.addLast(rootId)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (current in protectedIds || !out.add(current)) continue
                val children = folderChildrenIndex[current] ?: continue
                for (childId in children) {
                    if (childId !in protectedIds && childId !in out) {
                        queue.addLast(childId)
                    }
                }
            }
        }
    }

    fun currentIndexedItemCount(snapshot: InventoryState): Int {
        with(session) {
            if (snapshot.libraryRootId != null) {
                return snapshot.totalLoadedItemCount()
            }
            val indexed = synchronized(inventoryLock) { itemParentIndex.size }
            return if (indexed > 0 || snapshot.items.isEmpty()) indexed else snapshot.totalLoadedItemCount()
        }
    }

    fun addSessionJob(job: Job) {
        with(session) {
            synchronized(jobsLock) {
                jobs += job
            }
        }
    }

    fun trackSessionJob(job: Job) {
        with(session) {
            addSessionJob(job)
            val _ = job.invokeOnCompletion {
                synchronized(jobsLock) {
                    val _ = jobs.remove(job)
                }
            }
        }
    }

    private fun matchesInventoryDelivery(
        event: InventoryDeliveryEvent,
        targetFolders: Set<UUID>,
        expectedObjectId: UUID?,
    ): Boolean {
        with(session) {
            if (event.folderIds.any { it in targetFolders }) return true
            if (event.items.any { it.parentId in targetFolders || (expectedObjectId != null && it.id == expectedObjectId) }) {
                return true
            }
            return event.folders.any {
                it.id in targetFolders || it.parentId in targetFolders || (expectedObjectId != null && it.id == expectedObjectId)
            }
        }
    }

    fun hasInventoryObjectInCache(objectId: UUID): Boolean {
        with(session) {
            val inv = _inventory.value
            return inv.findItem(objectId) != null || inv.folders.containsKey(objectId)
        }
    }

    /**
     * Subscribes to [inventoryDeliveries] synchronously (via [CoroutineStart.UNDISPATCHED]) before
     * executing [sendAccept], then awaits a matching live delivery up to [inventoryOfferDeliveryTimeoutMs].
     * When a matching live delivery arrives in time, the live-merged cache is preserved and no fallback
     * folder fetch is issued. If the timeout expires without a matching delivery, each folder in
     * [targetFolders] is refreshed with `fetchInventoryFolder(folderId, force = true)`.
     *
     * Both the listener and wait coroutines are tracked as session jobs so [teardown] cancels them
     * cleanly on disconnect.
     */
    fun sendAcceptAndAwaitInventoryDelivery(
        targetFolders: List<UUID>,
        expectedObjectId: UUID? = null,
        sendAccept: () -> Unit,
    ) {
        with(session) {
            val normalizedTargetFolders = targetFolders.filter { it != Messages.NULL_UUID }.distinct()
            if (normalizedTargetFolders.isEmpty()) {
                sendAccept()
                return
            }
            val expectedId = expectedObjectId?.takeIf { it != Messages.NULL_UUID }
            val targetFolderSet = normalizedTargetFolders.toSet()
            val delivered = CompletableDeferred<Unit>()
            val listenerJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val _ = inventoryDeliveries.first { event ->
                    matchesInventoryDelivery(event, targetFolderSet, expectedId)
                }
                val _ = delivered.complete(Unit)
            }
            trackSessionJob(listenerJob)
            try {
                sendAccept()
            } catch (t: Throwable) {
                listenerJob.cancel()
                throw t
            }
            val waitJob = scope.launch {
                val receivedLiveDelivery = try {
                    if (delivered.isCompleted) {
                        true
                    } else {
                        withTimeoutOrNull(inventoryOfferDeliveryTimeoutMs.coerceAtLeast(0L)) {
                            delivered.await()
                        } != null
                    }
                } finally {
                    listenerJob.cancel()
                }
                if (receivedLiveDelivery) return@launch
                markInventoryFolderStale(*normalizedTargetFolders.toTypedArray())
                for (folderId in normalizedTargetFolders) {
                    try {
                        fetchInventoryFolder(folderId, force = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort fallback refresh; folder remains stale for UI/manual retry.
                    }
                }
            }
            trackSessionJob(waitJob)
        }
    }

    fun addCircuitJob(job: Job) {
        with(session) {
            synchronized(jobsLock) {
                circuitJobs += job
            }
        }
    }

    fun replaceCircuitJobs(newJobs: List<Job>): List<Job> = with(session) {
        synchronized(jobsLock) {
            val previous = circuitJobs.toList()
            circuitJobs.clear()
            circuitJobs.addAll(newJobs)
            previous
        }
    }

    fun clearGroupSessionReadiness() {
        with(session) {
            val _ = groupSessionEpoch.incrementAndGet()
            startedGroupSessions.clear()
            _readyGroupSessions.value = emptySet()
        }
    }

    /** Discards any buffered reconnect continuity snapshot and pending group rejoins. */
    fun clearReconnectSnapshot() {
        with(session) {
            synchronized(reconnectSnapshotLock) {
                reconnectSnapshot = null
                pendingGroupRejoinIds = emptyList()
            }
            _reconnectSnapshotActive.value = false
            _reconnectRestoreWatermark.value = ReconnectRestoreWatermark.EMPTY
        }
    }

    /** Clears preserved voice continuity, rejoin intent, and active call labels on terminal disconnect. */
    fun clearVoiceContinuity() {
        with(session) {
            voice.onDisconnected(preserveIntent = false)
            pendingOutgoingVoiceCall = null
            _activeVoiceChannelLabel.value = null
            _activeMultiagentCall.value = null
        }
    }

    fun resolvePendingLinkRequests(m: Incoming.UpdateCreateInventoryItem) {
        with(session) {
            if (pendingLinkRequests.isEmpty()) return
            if (m.items.isEmpty()) {
                if (!m.simApproved && m.transactionId != Messages.NULL_UUID) {
                    for (req in pendingLinkRequests.values.toList()) {
                        if (req.transactionId == m.transactionId && pendingLinkRequests.remove(req.callbackId, req)) {
                            req.deferred.complete(UdpLinkReply.Rejected)
                        }
                    }
                }
                return
            }
            for ((index, item) in m.items.withIndex()) {
                val itemCallbackId = m.callbackIds.getOrNull(index) ?: 0L
                val matched = when {
                    itemCallbackId != 0L -> pendingLinkRequests[itemCallbackId]?.takeIf { req ->
                        m.transactionId == Messages.NULL_UUID || req.transactionId == m.transactionId
                    }

                    m.transactionId != Messages.NULL_UUID -> pendingLinkRequests.values.firstOrNull {
                        it.transactionId == m.transactionId
                    }

                    else -> null
                } ?: if (m.transactionId != Messages.NULL_UUID) {
                    pendingLinkRequests.values.firstOrNull { it.transactionId == m.transactionId }
                } else {
                    null
                }
                if (matched != null && pendingLinkRequests.remove(matched.callbackId, matched)) {
                    val reply = if (!m.simApproved) {
                        UdpLinkReply.Rejected
                    } else {
                        UdpLinkReply.Approved(
                            item.id.takeIf { it != Messages.NULL_UUID && it != matched.targetId },
                        )
                    }
                    matched.deferred.complete(reply)
                }
            }
        }
    }

    fun applyInventoryFolderVersions(versions: Map<String, Int>) {
        with(session) {
            if (versions.isEmpty()) return
            val parsed = LinkedHashMap<UUID, Int>()
            for ((idStr, ver) in versions) {
                runCatching { UUID.fromString(idStr) }.getOrNull()?.let { parsed[it] = ver }
            }
            if (parsed.isEmpty()) return
            updateInventoryState { st, _ ->
                var changed = false
                val updated = HashMap(st.folders)
                for ((fid, ver) in parsed) {
                    val existing = updated[fid]
                    if (existing != null && ver > existing.version) {
                        updated[fid] = existing.copy(version = ver)
                        changed = true
                    }
                }
                if (changed) st.copy(folders = updated) else st
            }
        }
    }

    private fun incrementInventoryFolderVersion(folderIdStr: String) {
        with(session) {
            val fid = runCatching { UUID.fromString(folderIdStr) }.getOrNull() ?: return
            updateInventoryState { st, _ ->
                val existing = st.folders[fid] ?: return@updateInventoryState st
                st.copy(folders = st.folders + (fid to existing.copy(version = existing.version + 1)))
            }
            if (fid == currentOutfitFolderId()) {
                appearanceBakeCoordinator.markCofVersionStale()
            }
        }
    }

    fun setInventoryRepositoryForTest(repo: InventoryRepository?) {
        with(session) {
            synchronized(inventoryRepoLock) {
                inventoryRepoOverrideForTest = repo
            }
        }
    }

    fun inventoryRepository(): InventoryRepository {
        with(session) {
            inventoryRepoOverrideForTest?.let { return it }
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            synchronized(inventoryRepoLock) {
                val existing = cachedInventoryRepo
                if (existing != null && cachedInventoryAisUrl == aisUrl) {
                    return existing
                }
                val ais: AisOperations? = aisUrl?.let {
                    AisClient(
                        transport = HttpAisTransport(http),
                        capabilityUrl = it,
                        onFolderVersionsUpdated = ::applyInventoryFolderVersions,
                    )
                }
                val repo = InventoryRepository(
                    aisClient = ais,
                    udpDataSource = udpInventoryDataSource,
                    onUdpFolderMutated = ::incrementInventoryFolderVersion,
                )
                cachedInventoryRepo = repo
                cachedInventoryAisUrl = aisUrl
                return repo
            }
        }
    }

    fun resetInventoryRepository() {
        with(session) {
            synchronized(inventoryRepoLock) {
                cachedInventoryRepo = null
                cachedInventoryAisUrl = null
            }
        }
    }

    /** Applies the active account's persisted set of user-protected custom inventory folder UUIDs. */
    fun setUserProtectedFolderIds(ids: Set<UUID>) {
        with(session) {
            val snapshot = ids.toSet()
            updateInventoryState(folderIndexMaintained = true) { st, _ ->
                if (st.userProtectedFolderIds == snapshot) {
                    st
                } else {
                    st.copy(userProtectedFolderIds = snapshot)
                }
            }
        }
    }

    fun requireMutableFolder(folderId: UUID): InventoryFolder {
        with(session) {
            val state = _inventory.value
            val existing = state.folders[folderId]
                ?: throw IllegalArgumentException("Folder not found: $folderId")
            if (state.isLibraryFolder(folderId)) {
                val msg = "Library folder \"${existing.name}\" is read-only and cannot be modified."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.LibraryFolderReadOnly(existing.name),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            if (state.isSystemProtectedFolder(folderId)) {
                val msg = "System folder \"${existing.name}\" is protected and cannot be renamed, moved, or deleted."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.SystemFolderProtected(existing.name),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            if (state.isCurrentOutfitFolder(folderId)) {
                val msg = "Folders inside Current Outfit cannot be renamed, moved, or deleted."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.CurrentOutfitFoldersProtected,
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            if (state.isUserProtectedFolder(folderId)) {
                val msg = "Protected folder \"${existing.name}\" cannot be renamed, moved, deleted, or shared. Unprotect it first."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.UserFolderProtected(existing.name),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            val protectedDescendant = state.firstProtectedDescendant(folderId)
            if (protectedDescendant != null) {
                val msg = "Folder \"${existing.name}\" contains protected folder \"${protectedDescendant.name}\" and cannot be modified. Unprotect it first."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.AncestorContainsProtectedFolder(
                            folderName = existing.name,
                            protectedChildName = protectedDescendant.name,
                        ),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            return existing
        }
    }

    fun requireNotLibraryFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) {
        with(session) {
            if (_inventory.value.isLibraryFolder(folderId)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun requireNotTrashFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) {
        with(session) {
            val state = _inventory.value
            val trashId = state.trashFolderId()
            if ((trashId != null && folderId == trashId) || state.isFolderInTrash(folderId)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun requireNotLibraryItem(item: InventoryItem, message: String, typedReason: SessionNoticeReason) {
        with(session) {
            if (_inventory.value.isLibraryItem(item)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun requireEditableInventoryItem(
        item: InventoryItem,
        itemLabel: String,
    ): InventoryItem {
        with(session) {
            val itemKind = when (itemLabel) {
                "notecard" -> EditableInventoryItemKind.NOTECARD
                "script" -> EditableInventoryItemKind.SCRIPT
                else -> EditableInventoryItemKind.GESTURE
            }
            val inv = _inventory.value
            val resolved = inv.resolveItem(item)
            if (resolved.isLink) {
                val message = "This linked $itemLabel's original item is not loaded yet."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.LINK_TARGET_NOT_LOADED,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            if (inv.isLibraryItem(item) || inv.isLibraryItem(resolved)) {
                val message = "Library ${itemLabel}s are read-only. Copy the $itemLabel to your inventory before editing."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.LIBRARY_READ_ONLY,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
                val message = "Restore this $itemLabel from Trash before editing."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.IN_TRASH,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            if (!resolved.canOwnerModify) {
                val message = "This $itemLabel is no-modify and cannot be edited."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.NO_MODIFY,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            return resolved
        }
    }

    fun requireNotCurrentOutfitFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.CannotCreateInCurrentOutfit,
    ) {
        with(session) {
            if (_inventory.value.isCurrentOutfitFolder(folderId)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun requireItemNotInCurrentOutfit(item: InventoryItem, message: String, typedReason: SessionNoticeReason) {
        with(session) {
            if (_inventory.value.isItemInCurrentOutfit(item)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    /**
     * Returns the union of actively worn inventory item IDs across live [wornWearables],
     * live [wornAttachmentIds], and resolved `AT_LINK` targets inside the Current Outfit folder.
     */
    fun activeWornItemIds(inv: InventoryState = session._inventory.value): Set<UUID> = with(session) {
        inv.activeWornItemIds(
            wornWearables = wornWearables.value,
            wornAttachmentIds = wornAttachmentIds.value,
        )
    }

    fun requireItemNotActivelyWorn(
        itemId: UUID,
        item: InventoryItem?,
        action: WornItemBlockedAction,
    ) {
        with(session) {
            val state = _inventory.value
            if (itemId in activeWornItemIds(state)) {
                val cleanName = item?.name?.takeIf { it.isNotBlank() }
                val (msg, typedReason) = when (action) {
                    WornItemBlockedAction.TRASH -> {
                        val text = if (cleanName != null) {
                            "\"$cleanName\" is currently worn and cannot be moved to Trash. Take off or detach it first."
                        } else {
                            "Worn items cannot be moved to Trash. Take off or detach the worn item first."
                        }
                        text to SessionNoticeReason.WornItemCannotTrash(cleanName)
                    }

                    WornItemBlockedAction.DELETE,
                    WornItemBlockedAction.EMPTY,
                    -> {
                        val text = if (cleanName != null) {
                            "\"$cleanName\" is currently worn and cannot be deleted. Take off or detach it first."
                        } else {
                            "Worn items cannot be deleted. Take off or detach the worn item first."
                        }
                        text to SessionNoticeReason.WornItemCannotDelete(cleanName)
                    }

                    WornItemBlockedAction.SHARE -> {
                        val text = if (cleanName != null) {
                            "\"$cleanName\" is currently worn and cannot be shared without copy permission. Take off or detach it first."
                        } else {
                            "Worn no-copy items cannot be shared. Take off or detach the worn item first."
                        }
                        text to SessionNoticeReason.WornItemCannotShare(cleanName)
                    }
                }
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = typedReason,
                    ),
                )
                throw InventoryGuardException(typedReason, msg)
            }
        }
    }

    fun requireFolderHasNoWornDescendant(
        folder: InventoryFolder,
        action: WornItemBlockedAction,
    ) {
        with(session) {
            val state = _inventory.value
            val activeWorn = activeWornItemIds(state)
            val wornDescendant = if (action == WornItemBlockedAction.SHARE) {
                state.firstWornNoCopyDescendantItem(folder.id, activeWorn)
            } else {
                state.firstWornDescendantItem(folder.id, activeWorn)
            }
            if (wornDescendant != null) {
                val verb = when (action) {
                    WornItemBlockedAction.TRASH -> "moved to Trash"
                    WornItemBlockedAction.DELETE -> "deleted"
                    WornItemBlockedAction.EMPTY -> "emptied"
                    WornItemBlockedAction.SHARE -> "shared"
                }
                val msg = "Folder \"${folder.name}\" contains worn item \"${wornDescendant.name}\" and cannot be $verb. Take off or detach it first."
                val typedReason = SessionNoticeReason.AncestorContainsWornItem(
                    folderName = folder.name,
                    wornItemName = wornDescendant.name,
                    action = action,
                )
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = typedReason,
                    ),
                )
                throw InventoryGuardException(typedReason, msg)
            }
        }
    }

    /** Lazily hydrate both the `Favorites` (`typeDefault == 23`) and `Landmarks` (`typeDefault == 3`) folders. */
    suspend fun ensurePlacesFoldersLoaded() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            if (favoritesFolderId() == null || landmarksFolderId() == null) {
                val rootId = _inventory.value.rootId
                if (rootId != null) {
                    ensureInventoryFolderLoaded(rootId)
                }
            }
            favoritesFolderId()?.let { ensureInventoryFolderLoaded(it) }
            landmarksFolderId()?.let { ensureInventoryFolderLoaded(it) }
        }
    }

    /** Fire-and-forget wrapper for [ensurePlacesFoldersLoaded] safe to call from UI effects. */
    fun loadPlacesFolders() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            scope.launch {
                try {
                    ensurePlacesFoldersLoaded()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Non-fatal: Places UI falls back to already-loaded inventory items.
                }
            }
        }
    }

    /**
     * Lazily hydrate a personal landmark subfolder on demand when expanded in Places.
     * Rejects Library and Trash folders and returns `false` when disconnected.
     */
    suspend fun ensureLandmarkSubfolderLoaded(folderId: UUID): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            val inv = _inventory.value
            val trashId = inv.trashFolderId()
            if (inv.isLibraryFolder(folderId) || folderId == trashId || inv.isFolderInTrash(folderId)) {
                return false
            }
            return ensureInventoryFolderLoaded(folderId)
        }
    }

    /** Fire-and-forget wrapper for [ensureLandmarkSubfolderLoaded] safe to call from UI clicks. */
    fun loadLandmarkSubfolder(folderId: UUID) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            scope.launch {
                try {
                    val _ = ensureLandmarkSubfolderLoaded(folderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Non-fatal: Places UI preserves current folder state.
                }
            }
        }
    }

    /** Copy a landmark into the `Favorites` folder (`typeDefault == 23`) if not already pinned. */
    suspend fun pinLandmarkToFavoritesAsync(itemId: UUID): UUID? {
        with(session) {
            requireConnected()
            ensurePlacesFoldersLoaded()
            val inv = _inventory.value
            val favId = favoritesFolderId(inv)
                ?: throw IllegalStateException("This grid has no Favorites folder.")
            val source = inv.findItem(itemId)
                ?: throw IllegalArgumentException("Landmark not found: $itemId")
            if (source.parentId == favId) return source.id
            val sourceAssetId = inv.resolveItem(source).assetId
            val existingFav = inv.items[favId].orEmpty().firstOrNull { fav ->
                val favResolved = inv.resolveItem(fav)
                fav.id == source.id ||
                    (sourceAssetId != null && favResolved.assetId == sourceAssetId) ||
                    (sourceAssetId == null && fav.name.equals(source.name, ignoreCase = true))
            }
            if (existingFav != null) return existingFav.id
            return copyInventoryItemAsync(source.id, favId, newName = source.name)
        }
    }

    fun pinLandmarkToFavorites(itemId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    pinLandmarkToFavoritesAsync(itemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not pin landmark to Favorites", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.PIN_FAVORITE, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    fun requireLinkTargetEligible(
        state: InventoryState,
        item: InventoryItem,
        linkErrorMessage: String = "Cannot create a link to an existing link.",
    ) {
        with(session) {
            if (state.canCreateLinkTo(item)) return
            requireNotLibraryItem(
                item,
                "Cannot create a link to a Library item.",
                SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.CREATE_LINK),
            )
            requireItemNotInCurrentOutfit(
                item,
                "Cannot create a link from an item inside Current Outfit.",
                SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.CREATE_LINK),
            )
            if (state.isItemInTrash(item)) {
                val msg = "Restore \"${item.name}\" from Trash before creating a link."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.ItemInTrashBeforeAction(
                            item.name,
                            TrashBlockedAction.CREATE_LINK,
                        ),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            require(!item.isLink) { linkErrorMessage }
            throw IllegalArgumentException("Cannot create a link to \"${item.name}\".")
        }
    }
}

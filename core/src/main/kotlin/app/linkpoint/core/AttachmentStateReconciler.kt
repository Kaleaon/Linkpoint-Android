package app.linkpoint.core

import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Single write coordinator for local avatar attachment state in [ViewerSession].
 *
 * Wraps `attachedItemIds`, [WornAttachmentTracker], pending unknown-point batch attachments,
 * optimistic COF tracking sets, and region-transition reconciliation epochs so all local
 * attach, detach, replace, batch outfit, RLVa, and simulator lifecycle handlers mutate
 * attachment state through one consistent path.
 */
internal class AttachmentStateReconciler(
    internal val tracker: WornAttachmentTracker = WornAttachmentTracker(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val optimisticCofDedupWindowMs: Long = DEFAULT_OPTIMISTIC_COF_DEDUP_WINDOW_MS,
    private val worldAttachMatchWindowMs: Long = DEFAULT_WORLD_ATTACH_MATCH_WINDOW_MS,
    private val unknownPointReplaceWindowMs: Long = DEFAULT_UNKNOWN_POINT_REPLACE_WINDOW_MS,
    private val onBeforePublishTransitionPrune: (Set<UUID>) -> Unit = {},
) {
    data class PendingWorldAttachMatch(
        val localId: Long,
        val fullId: UUID?,
        val replace: Boolean,
    )

    private data class PendingWorldAttach(
        val localId: Long,
        val fullId: UUID?,
        val requestedAtMs: Long,
        val replace: Boolean = false,
    )

    data class PreBatchAttachmentSnapshot(
        val preBatchWornItemIds: Set<UUID>,
        val preBatchSceneLocalIds: Set<Long>,
        val preBatchItemIdsByPoint: Map<Int, Set<UUID>>,
    ) {
        val isEmpty: Boolean
            get() = preBatchWornItemIds.isEmpty() && preBatchSceneLocalIds.isEmpty() && preBatchItemIdsByPoint.isEmpty()
    }

    data class PendingReplacePointMatch(
        val attachmentPoint: Int,
        val batchItemIds: Set<UUID>,
        val preBatchSnapshot: PreBatchAttachmentSnapshot,
    )

    private data class PendingUnknownPointReplaceBatch(
        val createdAtMs: Long,
        val remainingUnknownPointItemIds: MutableSet<UUID>,
        val allBatchItemIds: Set<UUID>,
        val clearedAttachmentPoints: MutableSet<Int>,
        val preBatchSnapshot: PreBatchAttachmentSnapshot,
    )

    private data class RegionTransitionState(
        val epoch: Long,
        val startedAtMs: Long,
        val priorWornIds: Set<UUID>,
        val priorHudIds: Set<UUID>,
        val priorObjectIdsByItemId: Map<UUID, Set<UUID>>,
        val priorItemIdsByObjectId: Map<UUID, UUID>,
        val priorUnmappedAttachedFullIds: Set<UUID>,
        val confirmedItemIds: MutableSet<UUID> = LinkedHashSet(),
        val confirmedFullIds: MutableSet<UUID> = LinkedHashSet(),
        val pendingAppearanceFullIds: MutableSet<UUID> = LinkedHashSet(),
        val attachedDuringTransition: MutableSet<UUID> = LinkedHashSet(),
        val detachedDuringTransition: MutableSet<UUID> = LinkedHashSet(),
        val simulatorDetachedDuringTransition: MutableSet<UUID> = LinkedHashSet(),
        val detachedObjectIdsByItemId: MutableMap<UUID, MutableSet<UUID>> = LinkedHashMap(),
        var appearanceAttachmentsReceived: Boolean = false,
    )

    data class BatchAttachPlan<T>(
        val itemsToRez: List<T>,
        val alreadyWornItems: List<T>,
    )

    data class TransitionReconcileResult(
        val completed: Boolean = false,
        val prunedItemIds: Set<UUID> = emptySet(),
        val rlvaReleaseIds: Set<UUID> = emptySet(),
        // Evidence of deferred simulator detaches, not permission to delete COF links asynchronously.
        val deferredCofRemovalCandidates: Set<UUID> = emptySet(),
        val completedEpoch: Long? = null,
    )

    private val attachedItemIds = ConcurrentHashMap.newKeySet<UUID>()
    private val pendingUnknownPointItemIds = ConcurrentHashMap.newKeySet<UUID>()
    private val _wornAttachmentIds = MutableStateFlow<Set<UUID>>(emptySet())
    private val _pendingUnknownPointIds = MutableStateFlow<Set<UUID>>(emptySet())

    /** Reactive set of inventory item IDs attached during this session. */
    val wornAttachmentIds: StateFlow<Set<UUID>> = _wornAttachmentIds

    /** Reactive set of batch/default-point items awaiting simulator point confirmation. */
    val pendingUnknownPointIds: StateFlow<Set<UUID>> = _pendingUnknownPointIds

    private val pendingWorldAttaches = CopyOnWriteArrayList<PendingWorldAttach>()
    private val pendingOptimisticCofAdds = ConcurrentHashMap.newKeySet<UUID>()
    private val detachedDuringPendingOptimisticCofAdds = ConcurrentHashMap.newKeySet<UUID>()
    private val pendingDeferredCofRemovalItemIds = ConcurrentHashMap.newKeySet<UUID>()
    private val pendingReplaceBatchLock = Any()
    private val pendingUnknownPointReplaceBatches = ArrayList<PendingUnknownPointReplaceBatch>()
    private val knownObjectIdsByItemId = ConcurrentHashMap<UUID, MutableSet<UUID>>()
    private val knownUnmappedObjectIds = ConcurrentHashMap.newKeySet<UUID>()
    private val pausedDetachLock = Any()
    private val pausedSimulatorDetachedEvents = ArrayDeque<SceneStore.AttachmentLifecycleEvent.Detached>()
    private val recentOptimisticCofRemovals = ConcurrentHashMap<UUID, Long>()
    private val recentOptimisticDetaches = ConcurrentHashMap<UUID, Long>()
    private val recentOptimisticDetachedLocalIds = ConcurrentHashMap<Long, Long>()

    private val transitionLock = Any()
    private var transitionEpoch: Long = 0L
    private var activeTransition: RegionTransitionState? = null
    private val _regionTransitionActive = MutableStateFlow(false)

    /** Reactive indicator of whether a region-transition attachment reconciliation window is currently active. */
    val regionTransitionActive: StateFlow<Boolean> = _regionTransitionActive

    fun syncWornAttachmentIds() {
        _wornAttachmentIds.value = attachedItemIds.toSet()
        _pendingUnknownPointIds.value = pendingUnknownPointItemIds.toSet()
    }

    private fun syncPendingUnknownPointIds() {
        _pendingUnknownPointIds.value = pendingUnknownPointItemIds.toSet()
    }

    /** Current immutable snapshot of tracked worn attachment item IDs. */
    fun snapshotAttachedItemIds(): Set<UUID> = attachedItemIds.toSet()

    /**
     * Current immutable snapshot of known local attachment item and object UUIDs
     * (tracked worn item IDs, observed object fullIds, and active region-transition snapshots),
     * used as a fallback when the local avatar is not yet present in [SceneStore].
     */
    fun snapshotKnownLocalAttachmentIds(): Set<UUID> {
        val out = LinkedHashSet<UUID>(attachedItemIds)
        for (objIds in knownObjectIdsByItemId.values) {
            val _ = out.addAll(objIds)
        }
        val _ = out.addAll(knownUnmappedObjectIds)
        synchronized(transitionLock) {
            val transition = activeTransition
            if (transition != null) {
                val _ = out.addAll(transition.priorWornIds)
                for (objIds in transition.priorObjectIdsByItemId.values) {
                    val _ = out.addAll(objIds)
                }
                val _ = out.addAll(transition.priorUnmappedAttachedFullIds)
                val _ = out.addAll(transition.confirmedItemIds)
                val _ = out.addAll(transition.confirmedFullIds)
                val _ = out.addAll(transition.attachedDuringTransition)
                val _ = out.removeAll(transition.detachedDuringTransition)
                for (detachedObjs in transition.detachedObjectIdsByItemId.values) {
                    val _ = out.removeAll(detachedObjs)
                }
            }
        }
        return out
    }

    /**
     * Buffer a non-temporary simulator [SceneStore.AttachmentLifecycleEvent.Detached] event
     * that arrived while simulator attachment lifecycle processing was paused (e.g. during
     * transport recovery or an in-flight teleport).
     */
    fun enqueuePausedSimulatorDetached(event: SceneStore.AttachmentLifecycleEvent.Detached) {
        if (event.isTemporary) return
        synchronized(pausedDetachLock) {
            if (pausedSimulatorDetachedEvents.size >= MAX_PAUSED_DETACH_EVENTS) {
                val _ = pausedSimulatorDetachedEvents.removeFirst()
            }
            pausedSimulatorDetachedEvents.addLast(event)
        }
    }

    /** Whether any non-temporary simulator detach events are buffered awaiting lifecycle resume. */
    fun hasPausedSimulatorDetached(): Boolean = synchronized(pausedDetachLock) {
        pausedSimulatorDetachedEvents.isNotEmpty()
    }

    /** Drain and return all buffered non-temporary simulator detach events in FIFO order. */
    fun drainPausedSimulatorDetached(): List<SceneStore.AttachmentLifecycleEvent.Detached> = synchronized(pausedDetachLock) {
        if (pausedSimulatorDetachedEvents.isEmpty()) return emptyList()
        val drained = ArrayList<SceneStore.AttachmentLifecycleEvent.Detached>(pausedSimulatorDetachedEvents)
        pausedSimulatorDetachedEvents.clear()
        drained
    }

    /**
     * Collect simulator attachment lifecycle events to process, prepending any previously buffered
     * paused non-temporary detaches when [canProcessLifecycle] is true.
     */
    fun collectLifecycleEventsForReconcile(
        scene: SceneStore,
        ownerLocalId: Long,
        canProcessLifecycle: Boolean,
    ): List<SceneStore.AttachmentLifecycleEvent> {
        val buffered = if (canProcessLifecycle && hasPausedSimulatorDetached()) {
            drainPausedSimulatorDetached()
        } else {
            emptyList()
        }
        val live = scene.drainAttachmentLifecycleEvents(ownerLocalId)
        return when {
            buffered.isEmpty() -> live

            live.isEmpty() -> buffered

            else -> ArrayList<SceneStore.AttachmentLifecycleEvent>(buffered.size + live.size).apply {
                val _ = addAll(buffered)
                val _ = addAll(live)
            }
        }
    }

    private fun removePausedDetachesMatching(ids: Set<UUID>) {
        if (ids.isEmpty()) return
        synchronized(pausedDetachLock) {
            if (pausedSimulatorDetachedEvents.isEmpty()) return
            val _ = pausedSimulatorDetachedEvents.removeAll { ev ->
                (ev.attachItemId != null && ev.attachItemId in ids) ||
                    (ev.fullId != null && ev.fullId in ids)
            }
        }
    }

    /** Current immutable snapshot of batch/default-point items awaiting simulator point confirmation. */
    fun snapshotPendingUnknownPointItemIds(): Set<UUID> = pendingUnknownPointItemIds.toSet()

    /** Current region transition epoch counter (monotonically increasing per region switch). */
    fun currentTransitionEpoch(): Long = synchronized(transitionLock) { transitionEpoch }

    /** Whether a region-transition attachment reconciliation window is currently active. */
    fun hasActiveRegionTransition(): Boolean = synchronized(transitionLock) { activeTransition != null }

    /** Resolve the numeric attachment point (`1..55`) for [itemId] via live scene or fallback tracker. */
    fun resolvePointId(
        itemId: UUID,
        scene: SceneStore,
        selfId: UUID?,
    ): Int? = tracker.resolvePointId(itemId, scene, selfId)

    /** Resolve the canonical lowercase RLVa attachment point name for [itemId], or null if unknown. */
    fun resolvePointName(
        itemId: UUID,
        scene: SceneStore,
        selfId: UUID?,
    ): String? = tracker.resolvePointName(itemId, scene, selfId)

    /** Classify the attachment slot for [itemId] via live scene or fallback tracker (`BODY`, `HUD`, or `UNKNOWN`). */
    fun classifySlot(
        itemId: UUID,
        scene: SceneStore,
        selfId: UUID?,
    ): AttachmentSlotKind = tracker.classifySlot(itemId, scene, selfId)

    /**
     * Resolve a known attachment point (`1..55`) for any of [itemIds] from live scene objects
     * or [WornAttachmentTracker]. Used for default-point replacements (`attachmentPt == 0 && !add`).
     */
    fun resolveKnownPointId(
        itemIds: Collection<UUID>,
        scene: SceneStore,
        selfId: UUID?,
    ): Int? {
        for (id in itemIds) {
            val pt = tracker.resolvePointId(id, scene, selfId)
            if (pt != null && pt > 0) return pt
        }
        return null
    }

    /** Return all persistent attachment item IDs currently worn on [pointId] (`1..55`) for our own avatar. */
    fun itemIdsAtPoint(
        pointId: Int,
        scene: SceneStore,
        selfId: UUID?,
    ): Set<UUID> = tracker.itemIdsAtPoint(pointId, scene, selfId)
        .filterNotTo(LinkedHashSet()) { isRecentlyDetached(it) }

    /** Return all live temporary attachment root [SimObject]s currently worn on [pointId] (`1..55`) for our own avatar. */
    fun temporaryObjectsAtPoint(
        pointId: Int,
        scene: SceneStore,
        selfId: UUID?,
    ): List<SimObject> = tracker.temporaryObjectsAtPoint(pointId, scene, selfId)
        .filterNot(::isRecentlyDetachedSceneObject)

    /** Return all fallback-tracked item IDs recorded at [pointId] (`1..55`). */
    fun fallbackItemIdsAtPoint(pointId: Int): Set<UUID> = tracker.fallbackItemIdsAtPoint(pointId)

    /**
     * Record a local attach or replace request (inventory attach, RLVa shared attach, etc.).
     *
     * When [attachmentPt] masks (`and 0x7F`) to a positive point ID, records fallback points in
     * [WornAttachmentTracker] and clears any pending unknown-point state. When the masked point
     * is `0` (default point), registers [itemIds] in [pendingUnknownPointItemIds] until simulator
     * object updates or `AvatarAppearance` confirm the real point.
     */
    fun recordAttach(
        itemIds: Collection<UUID>,
        attachmentPt: Int,
        replacedIds: Set<UUID> = emptySet(),
        optimisticCofAddItemId: UUID? = null,
        recordReplacedOptimisticCofRemoval: Boolean = true,
    ) {
        if (replacedIds.isNotEmpty()) {
            val now = clock()
            attachedItemIds.removeAll(replacedIds)
            pendingUnknownPointItemIds.removeAll(replacedIds)
            for (replacedId in replacedIds) {
                tracker.removeFallback(replacedId)
                pendingOptimisticCofAdds.remove(replacedId)
                val _ = knownObjectIdsByItemId.remove(replacedId)
                val _ = knownUnmappedObjectIds.remove(replacedId)
                if (replacedId != Messages.NULL_UUID) {
                    recentOptimisticDetaches[replacedId] = now
                }
                if (recordReplacedOptimisticCofRemoval) {
                    recordOptimisticCofRemoval(replacedId)
                }
            }
            synchronized(transitionLock) {
                val transition = activeTransition
                if (transition != null) {
                    transition.attachedDuringTransition.removeAll(replacedIds)
                    transition.detachedDuringTransition.addAll(replacedIds)
                    transition.pendingAppearanceFullIds.removeAll(replacedIds)
                }
            }
        }
        val basePt = attachmentPt and ATTACHMENT_POINT_MASK
        for (id in itemIds) {
            if (id == Messages.NULL_UUID) continue
            recentOptimisticCofRemovals.remove(id)
            recentOptimisticDetaches.remove(id)
            pendingDeferredCofRemovalItemIds.remove(id)
            val _ = detachedDuringPendingOptimisticCofAdds.remove(id)
            attachedItemIds.add(id)
            if (basePt > 0) {
                pendingUnknownPointItemIds.remove(id)
                tracker.recordFallback(id, basePt)
            } else {
                pendingUnknownPointItemIds.add(id)
            }
        }
        synchronized(transitionLock) {
            val transition = activeTransition
            if (transition != null) {
                for (id in itemIds) {
                    if (id != Messages.NULL_UUID) {
                        transition.attachedDuringTransition.add(id)
                        transition.detachedDuringTransition.remove(id)
                        transition.simulatorDetachedDuringTransition.remove(id)
                        transition.detachedObjectIdsByItemId.remove(id)
                    }
                }
            }
        }
        if (optimisticCofAddItemId != null && optimisticCofAddItemId != Messages.NULL_UUID) {
            val _ = detachedDuringPendingOptimisticCofAdds.remove(optimisticCofAddItemId)
            pendingOptimisticCofAdds.add(optimisticCofAddItemId)
        }
        removePausedDetachesMatching(itemIds.toSet())
        syncWornAttachmentIds()
    }

    /**
     * Partition [candidates] into unworn items to rez and already-worn items to preserve,
     * deduplicating repeated target IDs within the same batch request.
     *
     * Treats a target ID as already worn only when it matches a live non-temporary self-attachment
     * in [scene] or an active entry in [attachedItemIds] (never consulting Current Outfit Folder links).
     */
    fun <T> planBatchAttach(
        candidates: List<T>,
        scene: SceneStore,
        selfId: UUID?,
        targetIdOf: (T) -> UUID,
        resolveTargetId: (UUID) -> UUID = { it },
        forceRezTargetIds: Set<UUID> = emptySet(),
    ): BatchAttachPlan<T> {
        if (candidates.isEmpty()) {
            return BatchAttachPlan(itemsToRez = emptyList(), alreadyWornItems = emptyList())
        }
        val forcedTargetIds = if (forceRezTargetIds.isEmpty()) {
            emptySet()
        } else {
            HashSet<UUID>(forceRezTargetIds.size * 2).apply {
                for (id in forceRezTargetIds) {
                    if (id == Messages.NULL_UUID) continue
                    this += id
                    val resolved = resolveTargetId(id)
                    if (resolved != Messages.NULL_UUID) {
                        this += resolved
                    }
                }
            }
        }
        val wornTargetIds = HashSet<UUID>()
        for (attachedId in attachedItemIds) {
            if (attachedId == Messages.NULL_UUID) continue
            wornTargetIds += attachedId
            val resolved = resolveTargetId(attachedId)
            if (resolved != Messages.NULL_UUID) {
                wornTargetIds += resolved
            }
        }
        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId }
        if (selfLocalId != null) {
            for (root in collectSelfAttachmentRoots(scene, selfLocalId)) {
                if (root.isTemporaryOnRez || isRecentlyDetachedSceneObject(root)) continue
                val attachItemId = root.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
                wornTargetIds += attachItemId
                val resolved = resolveTargetId(attachItemId)
                if (resolved != Messages.NULL_UUID) {
                    wornTargetIds += resolved
                }
            }
        }
        val seenUnwornTargets = HashSet<UUID>()
        val seenWornTargets = HashSet<UUID>()
        val itemsToRez = ArrayList<T>(candidates.size)
        val alreadyWornItems = ArrayList<T>()
        for (candidate in candidates) {
            val targetId = targetIdOf(candidate)
            if (targetId == Messages.NULL_UUID) continue
            if (targetId in wornTargetIds && targetId !in forcedTargetIds) {
                if (seenWornTargets.add(targetId)) {
                    alreadyWornItems += candidate
                }
            } else if (seenUnwornTargets.add(targetId)) {
                itemsToRez += candidate
            }
        }
        return BatchAttachPlan(
            itemsToRez = itemsToRez,
            alreadyWornItems = alreadyWornItems,
        )
    }

    /**
     * Record a batch outfit attach (e.g. `RezMultipleAttachmentsFromInv` with `ATTACHMENT_ADD_FLAG`).
     * Registers [itemIds] as worn and tracks unknown-point confirmation only for items that do not
     * already have a known attachment point in [WornAttachmentTracker] or the live non-temporary [scene].
     */
    fun recordBatchPendingAttach(
        itemIds: Collection<UUID>,
        scene: SceneStore? = null,
        selfId: UUID? = null,
        resolveTargetId: (UUID) -> UUID = { it },
        optimisticCofAddItemIds: Collection<UUID> = emptyList(),
    ) {
        if (itemIds.isEmpty() && optimisticCofAddItemIds.isEmpty()) return
        val pausedDetachClearIds = LinkedHashSet<UUID>()
        for (id in itemIds) {
            if (id == Messages.NULL_UUID) continue
            recentOptimisticCofRemovals.remove(id)
            recentOptimisticDetaches.remove(id)
            pendingDeferredCofRemovalItemIds.remove(id)
            val _ = detachedDuringPendingOptimisticCofAdds.remove(id)
            attachedItemIds.add(id)
            pausedDetachClearIds += id
            val targetId = resolveTargetId(id).takeUnless { it == Messages.NULL_UUID } ?: id
            val _ = recentOptimisticCofRemovals.remove(targetId)
            val _ = recentOptimisticDetaches.remove(targetId)
            pausedDetachClearIds += targetId
            val hasKnownPoint = hasKnownAttachmentPoint(id, scene, selfId) ||
                (targetId != id && hasKnownAttachmentPoint(targetId, scene, selfId))
            if (hasKnownPoint) {
                pendingUnknownPointItemIds.remove(id)
            } else {
                pendingUnknownPointItemIds.add(id)
            }
        }
        synchronized(transitionLock) {
            val transition = activeTransition
            if (transition != null) {
                for (id in itemIds) {
                    if (id != Messages.NULL_UUID) {
                        transition.attachedDuringTransition.add(id)
                        transition.detachedDuringTransition.remove(id)
                        transition.simulatorDetachedDuringTransition.remove(id)
                        transition.detachedObjectIdsByItemId.remove(id)
                    }
                }
            }
        }
        for (id in optimisticCofAddItemIds) {
            if (id != Messages.NULL_UUID) {
                val _ = recentOptimisticDetaches.remove(id)
                val _ = detachedDuringPendingOptimisticCofAdds.remove(id)
                pendingOptimisticCofAdds.add(id)
                pausedDetachClearIds += id
            }
        }
        removePausedDetachesMatching(pausedDetachClearIds)
        syncWornAttachmentIds()
    }

    private fun hasKnownAttachmentPoint(
        itemId: UUID,
        scene: SceneStore?,
        selfId: UUID?,
    ): Boolean {
        val fallbackPt = tracker.fallbackPointId(itemId)
        if (fallbackPt != null && fallbackPt > 0) return true
        if (scene == null) return false
        val myLocalId = WornAttachmentTracker.selfAvatarLocalId(scene, selfId) ?: return false
        val obj = scene.findByAttachItemId(itemId, ownerLocalId = myLocalId) ?: return false
        return !obj.isTemporaryOnRez && obj.attachmentPoint > 0
    }

    /** Record a local detach (inventory detach, scene detach, detach-all, or RLVa shared detach). */
    fun recordDetach(
        idsToClear: Collection<UUID>,
        recordOptimisticCofRemoval: Boolean,
        localIdsToClear: Collection<Long> = emptyList(),
    ) {
        if (idsToClear.isEmpty() && localIdsToClear.isEmpty()) return
        val now = clock()
        for (localId in localIdsToClear) {
            if (localId > 0L) {
                recentOptimisticDetachedLocalIds[localId] = now
            }
        }
        val clearSet = idsToClear.filterTo(LinkedHashSet()) { it != Messages.NULL_UUID }
        if (clearSet.isEmpty()) return
        attachedItemIds.removeAll(clearSet)
        pendingUnknownPointItemIds.removeAll(clearSet)
        for (id in clearSet) {
            tracker.removeFallback(id)
            pendingOptimisticCofAdds.remove(id)
            val _ = knownObjectIdsByItemId.remove(id)
            val _ = knownUnmappedObjectIds.remove(id)
            recentOptimisticDetaches[id] = now
            if (recordOptimisticCofRemoval) {
                recordOptimisticCofRemoval(id)
            }
        }
        synchronized(transitionLock) {
            val transition = activeTransition
            if (transition != null) {
                transition.attachedDuringTransition.removeAll(clearSet)
                transition.detachedDuringTransition.addAll(clearSet)
                transition.pendingAppearanceFullIds.removeAll(clearSet)
            }
        }
        prunePendingUnknownPointReplaceBatchesForDetached(clearSet)
        syncWornAttachmentIds()
    }

    /** Record an outgoing `ObjectAttach` for a rezzed world object until simulator confirmation. */
    fun recordWorldAttach(
        localId: Long,
        fullId: UUID?,
        replace: Boolean = false,
    ) {
        if (localId > 0L) {
            val _ = recentOptimisticDetachedLocalIds.remove(localId)
        }
        if (fullId != null && fullId != Messages.NULL_UUID) {
            val _ = recentOptimisticDetaches.remove(fullId)
        }
        val _ = pendingWorldAttaches.add(
            PendingWorldAttach(
                localId = localId,
                fullId = fullId,
                requestedAtMs = clock(),
                replace = replace,
            ),
        )
    }

    fun consumePendingWorldAttach(localId: Long, fullId: UUID?): PendingWorldAttachMatch? {
        if (pendingWorldAttaches.isEmpty()) return null
        val now = clock()
        val expired = pendingWorldAttaches.filter { now - it.requestedAtMs > worldAttachMatchWindowMs }
        if (expired.isNotEmpty()) {
            val _ = pendingWorldAttaches.removeAll(expired.toSet())
        }
        val exact = pendingWorldAttaches.firstOrNull {
            it.localId == localId || (fullId != null && it.fullId == fullId)
        } ?: return null
        return if (pendingWorldAttaches.remove(exact)) {
            PendingWorldAttachMatch(
                localId = exact.localId,
                fullId = exact.fullId,
                replace = exact.replace,
            )
        } else {
            null
        }
    }

    /**
     * Snapshot all currently worn non-temporary attachments before dispatching a multi-item
     * unknown-point replace batch, so simulator confirmation of each item's discovered point can
     * detach only pre-existing non-batch attachments on that point.
     */
    fun snapshotPreBatchWornAttachments(
        scene: SceneStore,
        selfId: UUID?,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ): PreBatchAttachmentSnapshot {
        val temporaryItemIds = HashSet<UUID>()
        val preBatchSceneLocalIds = LinkedHashSet<Long>()
        val preBatchWornItemIds = LinkedHashSet<UUID>()
        val preBatchItemIdsByPoint = LinkedHashMap<Int, MutableSet<UUID>>()
        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId }

        if (selfLocalId != null) {
            for (root in collectSelfAttachmentRoots(scene, selfLocalId)) {
                if (isRecentlyDetachedSceneObject(root)) continue
                val attachItemId = root.attachItemId?.takeUnless { it == Messages.NULL_UUID }
                if (root.isTemporaryOnRez) {
                    if (attachItemId != null) {
                        val _ = temporaryItemIds.addAll(expandIds(setOf(attachItemId)))
                    }
                    continue
                }
                val _ = preBatchSceneLocalIds.add(root.localId)
                if (attachItemId != null) {
                    val expanded = expandIds(setOf(attachItemId))
                    val _ = preBatchWornItemIds.addAll(expanded)
                    if (root.attachmentPoint > 0) {
                        val _ = preBatchItemIdsByPoint.getOrPut(root.attachmentPoint) { LinkedHashSet() }.addAll(expanded)
                    }
                }
            }
        }

        for (attachedId in attachedItemIds) {
            if (attachedId == Messages.NULL_UUID || attachedId in temporaryItemIds) continue
            val expanded = expandIds(setOf(attachedId))
            if (expanded.any { it in temporaryItemIds }) continue
            val _ = preBatchWornItemIds.addAll(expanded)
            val pt = tracker.resolvePointId(attachedId, scene, selfId)
            if (pt != null && pt > 0) {
                val _ = preBatchItemIdsByPoint.getOrPut(pt) { LinkedHashSet() }.addAll(expanded)
            }
        }

        return PreBatchAttachmentSnapshot(
            preBatchWornItemIds = preBatchWornItemIds,
            preBatchSceneLocalIds = preBatchSceneLocalIds,
            preBatchItemIdsByPoint = preBatchItemIdsByPoint.mapValues { (_, ids) -> ids.toSet() },
        )
    }

    /**
     * Register a bounded pending replace-on-confirm batch for multi-item unknown-point RLVa
     * replace commands (`@attach`, `@attachall`, `@attachthis`, `@attachallthis`).
     */
    fun registerPendingUnknownPointReplaceBatch(
        unknownPointItemIds: Set<UUID>,
        allBatchItemIds: Set<UUID>,
        clearedAttachmentPoints: Set<Int>,
        preBatchSnapshot: PreBatchAttachmentSnapshot,
    ) {
        val cleanedUnknownIds = unknownPointItemIds.filterTo(LinkedHashSet()) { it != Messages.NULL_UUID }
        if (cleanedUnknownIds.isEmpty() || preBatchSnapshot.isEmpty) return
        val cleanedAllBatchIds = allBatchItemIds.filterTo(LinkedHashSet()) { it != Messages.NULL_UUID }
        val now = clock()
        synchronized(pendingReplaceBatchLock) {
            pruneExpiredPendingReplaceBatchesLocked(now)
            while (pendingUnknownPointReplaceBatches.size >= MAX_PENDING_REPLACE_BATCHES) {
                val _ = pendingUnknownPointReplaceBatches.removeAt(0)
            }
            val _ = pendingUnknownPointReplaceBatches.add(
                PendingUnknownPointReplaceBatch(
                    createdAtMs = now,
                    remainingUnknownPointItemIds = cleanedUnknownIds,
                    allBatchItemIds = cleanedAllBatchIds,
                    clearedAttachmentPoints = clearedAttachmentPoints.toMutableSet(),
                    preBatchSnapshot = preBatchSnapshot,
                ),
            )
        }
    }

    /**
     * Match a simulator `Attached` confirmation with a concrete [attachmentPoint] against active
     * pending replace-on-confirm batches. Marks newly discovered points cleared once per batch and
     * returns the snapshot matches whose pre-existing non-batch items should be detached.
     */
    fun consumePendingUnknownPointReplaceMatches(
        attachItemIds: Set<UUID>,
        attachmentPoint: Int,
    ): List<PendingReplacePointMatch> {
        val basePt = attachmentPoint and ATTACHMENT_POINT_MASK
        if (basePt <= 0 || attachItemIds.isEmpty()) return emptyList()
        val now = clock()
        synchronized(pendingReplaceBatchLock) {
            pruneExpiredPendingReplaceBatchesLocked(now)
            if (pendingUnknownPointReplaceBatches.isEmpty()) return emptyList()
            val matches = ArrayList<PendingReplacePointMatch>()
            val iterator = pendingUnknownPointReplaceBatches.iterator()
            while (iterator.hasNext()) {
                val batch = iterator.next()
                if (attachItemIds.none { it in batch.remainingUnknownPointItemIds }) continue
                val _ = batch.remainingUnknownPointItemIds.removeAll(attachItemIds)
                if (batch.clearedAttachmentPoints.add(basePt)) {
                    val _ = matches.add(
                        PendingReplacePointMatch(
                            attachmentPoint = basePt,
                            batchItemIds = batch.allBatchItemIds,
                            preBatchSnapshot = batch.preBatchSnapshot,
                        ),
                    )
                }
                if (batch.remainingUnknownPointItemIds.isEmpty()) {
                    iterator.remove()
                }
            }
            return matches
        }
    }

    private fun pruneExpiredPendingReplaceBatchesLocked(now: Long) {
        if (pendingUnknownPointReplaceBatches.isEmpty()) return
        val _ = pendingUnknownPointReplaceBatches.removeAll { now - it.createdAtMs > unknownPointReplaceWindowMs }
    }

    private fun prunePendingUnknownPointReplaceBatchesForDetached(detachedIds: Set<UUID>) {
        if (detachedIds.isEmpty()) return
        synchronized(pendingReplaceBatchLock) {
            if (pendingUnknownPointReplaceBatches.isEmpty()) return
            val iterator = pendingUnknownPointReplaceBatches.iterator()
            while (iterator.hasNext()) {
                val batch = iterator.next()
                val _ = batch.remainingUnknownPointItemIds.removeAll(detachedIds)
                if (batch.remainingUnknownPointItemIds.isEmpty()) {
                    iterator.remove()
                }
            }
        }
    }

    fun markPendingOptimisticCofAdd(itemId: UUID) {
        val _ = detachedDuringPendingOptimisticCofAdds.remove(itemId)
        pendingOptimisticCofAdds.add(itemId)
    }

    fun clearPendingOptimisticCofAdd(itemId: UUID) {
        pendingOptimisticCofAdds.remove(itemId)
    }

    fun clearPendingOptimisticCofAdds(itemIds: Collection<UUID>) {
        for (id in itemIds) {
            pendingOptimisticCofAdds.remove(id)
        }
    }

    fun isPendingOptimisticCofAdd(itemId: UUID): Boolean = itemId in pendingOptimisticCofAdds

    fun hasAnyPendingOptimisticCofAdd(itemIds: Collection<UUID>): Boolean = itemIds.any { it in pendingOptimisticCofAdds }

    /**
     * Consume and return any IDs from [itemIds] for which a simulator `Detached` event arrived
     * while an optimistic COF add was in flight.
     */
    fun consumeDetachedDuringPendingOptimisticCofAdds(itemIds: Collection<UUID>): Set<UUID> {
        if (itemIds.isEmpty() || detachedDuringPendingOptimisticCofAdds.isEmpty()) return emptySet()
        val detached = LinkedHashSet<UUID>()
        for (id in itemIds) {
            if (detachedDuringPendingOptimisticCofAdds.remove(id)) {
                val _ = detached.add(id)
            }
        }
        return detached
    }

    fun recordOptimisticCofRemoval(itemId: UUID) {
        recentOptimisticCofRemovals[itemId] = clock()
    }

    fun clearOptimisticCofRemovals(itemIds: Collection<UUID>) {
        for (id in itemIds) {
            val _ = recentOptimisticCofRemovals.remove(id)
        }
    }

    fun consumeOptimisticCofRemoval(itemId: UUID): Boolean {
        val ts = recentOptimisticCofRemovals.remove(itemId) ?: return false
        return clock() - ts <= optimisticCofDedupWindowMs
    }

    /** Non-consuming check for whether [id] was recently detached locally while awaiting simulator `KillObject`. */
    fun isRecentlyDetached(id: UUID): Boolean {
        val ts = recentOptimisticDetaches[id] ?: return false
        if (clock() - ts <= optimisticCofDedupWindowMs) return true
        val _ = recentOptimisticDetaches.remove(id, ts)
        return false
    }

    /** Non-consuming check for whether scene object [localId] was recently detached locally while awaiting simulator `KillObject`. */
    fun isRecentlyDetachedLocalId(localId: Long): Boolean {
        val ts = recentOptimisticDetachedLocalIds[localId] ?: return false
        if (clock() - ts <= optimisticCofDedupWindowMs) return true
        val _ = recentOptimisticDetachedLocalIds.remove(localId, ts)
        return false
    }

    /** Non-consuming check for whether [obj] was recently detached locally by `localId`, `fullId`, or `attachItemId`. */
    fun isRecentlyDetachedSceneObject(obj: SimObject): Boolean {
        if (obj.localId > 0L && isRecentlyDetachedLocalId(obj.localId)) return true
        val fullId = obj.fullId?.takeUnless { it == Messages.NULL_UUID }
        if (fullId != null && isRecentlyDetached(fullId)) return true
        val attachItemId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
        if (attachItemId != null && isRecentlyDetached(attachItemId)) return true
        return false
    }

    /**
     * Reconcile a simulator-driven [SceneStore.AttachmentLifecycleEvent.Attached] event for the local avatar.
     * Promotes any pending unknown-point item once the simulator reports its concrete [attachmentPoint].
     */
    fun onSimulatorAttached(
        attachItemId: UUID,
        fullId: UUID?,
        attachmentPoint: Int,
        localId: Long? = null,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ) {
        if (attachItemId == Messages.NULL_UUID) return
        val _ = recentOptimisticCofRemovals.remove(attachItemId)
        val _ = recentOptimisticDetaches.remove(attachItemId)
        if (fullId != null) {
            val _ = recentOptimisticDetaches.remove(fullId)
        }
        if (localId != null && localId > 0L) {
            val _ = recentOptimisticDetachedLocalIds.remove(localId)
        }
        val changed = attachedItemIds.add(attachItemId)
        val basePt = attachmentPoint and ATTACHMENT_POINT_MASK
        val expanded = expandIds(setOf(attachItemId))
        for (id in expanded) {
            val _ = recentOptimisticDetaches.remove(id)
        }
        pendingDeferredCofRemovalItemIds.removeAll(expanded)
        val _ = detachedDuringPendingOptimisticCofAdds.remove(attachItemId)
        val _ = detachedDuringPendingOptimisticCofAdds.removeAll(expanded)
        removePausedDetachesMatching(expanded)
        if (fullId != null && fullId != Messages.NULL_UUID) {
            for (id in expanded) {
                val _ = knownObjectIdsByItemId.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }.add(fullId)
            }
        }
        var pendingChanged = false
        if (basePt > 0) {
            pendingChanged = pendingUnknownPointItemIds.removeAll(expanded)
            tracker.recordFallback(attachItemId, basePt)
        }
        synchronized(transitionLock) {
            val transition = activeTransition
            if (transition != null) {
                transition.confirmedItemIds.addAll(expanded)
                transition.detachedDuringTransition.removeAll(expanded)
                transition.simulatorDetachedDuringTransition.removeAll(expanded)
                for (id in expanded) {
                    transition.detachedObjectIdsByItemId.remove(id)
                }
                if (fullId != null) {
                    transition.confirmedFullIds.add(fullId)
                    transition.pendingAppearanceFullIds.remove(fullId)
                }
            }
        }
        if (changed) {
            syncWornAttachmentIds()
        } else if (pendingChanged) {
            syncPendingUnknownPointIds()
        }
    }

    /** Reconcile a simulator-driven [SceneStore.AttachmentLifecycleEvent.Detached] event for the local avatar. */
    fun onSimulatorDetached(
        idsToClear: Set<UUID>,
        localIdsToClear: Set<Long> = emptySet(),
    ) {
        if (idsToClear.isEmpty() && localIdsToClear.isEmpty()) return
        for (localId in localIdsToClear) {
            if (localId > 0L) {
                val _ = recentOptimisticDetachedLocalIds.remove(localId)
            }
        }
        if (idsToClear.isEmpty()) return
        val changed = attachedItemIds.removeAll(idsToClear)
        val pendingChanged = pendingUnknownPointItemIds.removeAll(idsToClear)
        for (id in idsToClear) {
            val _ = recentOptimisticDetaches.remove(id)
            tracker.removeFallback(id)
            if (pendingOptimisticCofAdds.remove(id)) {
                val _ = detachedDuringPendingOptimisticCofAdds.add(id)
            }
            val _ = knownObjectIdsByItemId.remove(id)
            val _ = knownUnmappedObjectIds.remove(id)
        }
        prunePendingUnknownPointReplaceBatchesForDetached(idsToClear)
        synchronized(transitionLock) {
            val transition = activeTransition
            if (transition != null) {
                transition.confirmedItemIds.removeAll(idsToClear)
                transition.confirmedFullIds.removeAll(idsToClear)
                transition.attachedDuringTransition.removeAll(idsToClear)
                transition.detachedDuringTransition.addAll(idsToClear)
                transition.pendingAppearanceFullIds.removeAll(idsToClear)
            }
        }
        if (changed) {
            syncWornAttachmentIds()
        } else if (pendingChanged) {
            syncPendingUnknownPointIds()
        }
    }

    /**
     * Defer a non-temporary simulator [SceneStore.AttachmentLifecycleEvent.Detached] event that arrived
     * while a region-transition reconciliation window is active.
     *
     * Preserves worn tracking, RLVa locks, and COF links until [finalizeTransition] confirms whether the
     * item stayed detached or was re-confirmed by `AvatarAppearance` or a live scene object.
     *
     * @return `true` if an active transition recorded the detach, or `false` if no transition is active.
     */
    fun recordTransitionSimulatorDetached(
        idsToClear: Set<UUID>,
        fullId: UUID?,
        descendantFullIds: Set<UUID>,
    ): Boolean {
        if (idsToClear.isEmpty()) return false
        val objectIds = LinkedHashSet<UUID>()
        fullId?.takeUnless { it == Messages.NULL_UUID }?.let { objectIds.add(it) }
        for (descendantId in descendantFullIds) {
            if (descendantId != Messages.NULL_UUID) {
                objectIds.add(descendantId)
            }
        }
        return synchronized(transitionLock) {
            val transition = activeTransition ?: return false
            transition.confirmedItemIds.removeAll(idsToClear)
            transition.confirmedFullIds.removeAll(idsToClear)
            transition.confirmedFullIds.removeAll(objectIds)
            transition.attachedDuringTransition.removeAll(idsToClear)
            transition.pendingAppearanceFullIds.removeAll(idsToClear)
            transition.pendingAppearanceFullIds.removeAll(objectIds)
            transition.detachedDuringTransition.addAll(idsToClear)
            transition.simulatorDetachedDuringTransition.addAll(idsToClear)
            if (objectIds.isNotEmpty()) {
                for (id in idsToClear) {
                    val bucket = transition.detachedObjectIdsByItemId.getOrPut(id) { LinkedHashSet() }
                    bucket.addAll(objectIds)
                }
            }
            true
        }
    }

    /**
     * Start a new region-transition reconciliation epoch before [SceneStore.clear].
     * Snapshots prior worn item IDs and scene object UUIDs (so lost attachments can release
     * RLVa restrictions after reconciliation) and clears stale optimistic COF and paused detach entries.
     */
    fun beginRegionTransition(
        scene: SceneStore,
        selfId: UUID?,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ): Long {
        pendingOptimisticCofAdds.clear()
        detachedDuringPendingOptimisticCofAdds.clear()
        recentOptimisticCofRemovals.clear()
        recentOptimisticDetaches.clear()
        recentOptimisticDetachedLocalIds.clear()
        pendingWorldAttaches.clear()
        synchronized(pendingReplaceBatchLock) {
            pendingUnknownPointReplaceBatches.clear()
        }
        synchronized(pausedDetachLock) {
            pausedSimulatorDetachedEvents.clear()
        }

        val priorWorn = LinkedHashSet<UUID>(attachedItemIds)
        val priorHuds = LinkedHashSet<UUID>()
        val objectIdsByItem = LinkedHashMap<UUID, MutableSet<UUID>>()
        val unmappedFullIds = LinkedHashSet<UUID>()

        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId }
        if (selfLocalId != null) {
            val attachedRoots = collectSelfAttachmentRoots(scene, selfLocalId)
            for (root in attachedRoots) {
                val subtreeIds = collectSubtreeFullIds(scene, root)
                if (root.isTemporaryOnRez) {
                    unmappedFullIds.addAll(subtreeIds)
                    root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { unmappedFullIds.add(it) }
                    continue
                }
                val attachItemId = root.attachItemId?.takeUnless { it == Messages.NULL_UUID }
                if (attachItemId != null) {
                    val expanded = expandIds(setOf(attachItemId))
                    priorWorn.addAll(expanded)
                    if (AttachmentPoint.isHud(root.attachmentPoint)) {
                        priorHuds.addAll(expanded)
                    }
                    for (id in expanded) {
                        val bucket = objectIdsByItem.getOrPut(id) { LinkedHashSet() }
                        bucket.addAll(subtreeIds)
                        val _ = knownObjectIdsByItemId.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }.addAll(subtreeIds)
                    }
                } else {
                    unmappedFullIds.addAll(subtreeIds)
                }
            }
            knownUnmappedObjectIds.clear()
            val _ = knownUnmappedObjectIds.addAll(unmappedFullIds)
        } else {
            for ((itemId, objIds) in knownObjectIdsByItemId) {
                if (itemId in priorWorn && objIds.isNotEmpty()) {
                    val bucket = objectIdsByItem.getOrPut(itemId) { LinkedHashSet() }
                    val _ = bucket.addAll(objIds)
                }
            }
            val _ = unmappedFullIds.addAll(knownUnmappedObjectIds)
        }

        for (itemId in priorWorn) {
            if (itemId in priorHuds) continue
            val pointId = tracker.resolvePointId(itemId, scene, selfId)
            if (pointId != null && AttachmentPoint.isHud(pointId)) {
                priorHuds.addAll(expandIds(setOf(itemId)))
            }
        }

        val itemIdsByObject = LinkedHashMap<UUID, UUID>()
        for ((itemId, objIds) in objectIdsByItem) {
            for (objId in objIds) {
                if (objId !in itemIdsByObject) {
                    itemIdsByObject[objId] = itemId
                }
            }
        }

        return synchronized(transitionLock) {
            val nextEpoch = ++transitionEpoch
            activeTransition = RegionTransitionState(
                epoch = nextEpoch,
                startedAtMs = clock(),
                priorWornIds = priorWorn,
                priorHudIds = priorHuds,
                priorObjectIdsByItemId = objectIdsByItem.mapValues { (_, v) -> v.toSet() },
                priorItemIdsByObjectId = itemIdsByObject,
                priorUnmappedAttachedFullIds = unmappedFullIds,
            )
            _regionTransitionActive.value = true
            nextEpoch
        }
    }

    /**
     * Abort an active region transition matching [epoch] (for example when region entry times out,
     * is cancelled, or returns early before handoff completes) without pruning prior worn items.
     *
     * @return `true` if a matching active transition was cleared, or `false` otherwise.
     */
    fun abortRegionTransition(epoch: Long): Boolean = synchronized(transitionLock) {
        val transition = activeTransition ?: return false
        if (transition.epoch != epoch) return false
        activeTransition = null
        _regionTransitionActive.value = false
        true
    }

    /**
     * Queue COF link removals that could not be executed immediately because session lifecycle
     * guards blocked COF mutation or the Current Outfit Folder was not yet known.
     */
    fun enqueueDeferredCofRemovals(itemIds: Collection<UUID>) {
        for (id in itemIds) {
            if (id != Messages.NULL_UUID) {
                pendingDeferredCofRemovalItemIds.add(id)
            }
        }
    }

    /** Whether any deferred COF link removals are currently queued for flushing. */
    fun hasPendingDeferredCofRemovals(): Boolean = pendingDeferredCofRemovalItemIds.isNotEmpty()

    /** Drain and return all currently queued deferred COF removal item IDs. */
    fun drainDeferredCofRemovals(): Set<UUID> {
        if (pendingDeferredCofRemovalItemIds.isEmpty()) return emptySet()
        val drained = LinkedHashSet<UUID>()
        val iterator = pendingDeferredCofRemovalItemIds.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            if (pendingDeferredCofRemovalItemIds.remove(id)) {
                drained.add(id)
            }
        }
        return drained
    }

    /**
     * Consume the local avatar's authoritative `Incoming.AvatarAppearance.attachments` list.
     * Updates worn trackers and, if a region transition is active and all pending appearance
     * objects and prior HUDs are resolved, completes reconciliation and prunes unconfirmed items.
     */
    fun onAvatarAppearanceAttachments(
        attachments: List<Pair<UUID, Int>>,
        scene: SceneStore,
        selfId: UUID?,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ): TransitionReconcileResult {
        var wornChanged = false
        val confirmedIds = LinkedHashSet<UUID>()
        val confirmedFulls = LinkedHashSet<UUID>()
        val resolvedFulls = LinkedHashSet<UUID>()
        val pendingFulls = LinkedHashSet<UUID>()
        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId }
        val (priorWornIds, priorItemIdsByObjectId) = synchronized(transitionLock) {
            val t = activeTransition
            if (t != null) t.priorWornIds to t.priorItemIdsByObjectId else emptySet<UUID>() to emptyMap()
        }

        for ((rawId, rawPoint) in attachments) {
            if (rawId == Messages.NULL_UUID) continue
            val liveByFull = scene.findByFullId(rawId)
            val liveObj = liveByFull ?: selfLocalId?.let { scene.findByAttachItemId(rawId, ownerLocalId = it) }
            if (liveObj?.isTemporaryOnRez == true) {
                confirmedFulls.add(rawId)
                resolvedFulls.add(rawId)
                liveObj.fullId?.let {
                    confirmedFulls.add(it)
                    resolvedFulls.add(it)
                }
                liveObj.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                    confirmedFulls.add(it)
                    resolvedFulls.add(it)
                }
                continue
            }
            val resolvedItemId = liveByFull?.attachItemId?.takeUnless { it == Messages.NULL_UUID }
                ?: priorItemIdsByObjectId[rawId]
                ?: rawId.takeIf {
                    it in attachedItemIds ||
                        it in priorWornIds ||
                        scene.findByAttachItemId(it, ownerLocalId = selfLocalId) != null
                }
            confirmedFulls.add(rawId)
            pendingDeferredCofRemovalItemIds.remove(rawId)
            liveByFull?.fullId?.let { confirmedFulls.add(it) }

            if (resolvedItemId == null) {
                pendingFulls.add(rawId)
                continue
            }

            val expanded = expandIds(setOf(resolvedItemId))
            confirmedIds.addAll(expanded)
            pendingDeferredCofRemovalItemIds.removeAll(expanded)
            removePausedDetachesMatching(expanded)
            resolvedFulls.add(rawId)
            liveByFull?.fullId?.let { liveFullId ->
                resolvedFulls.add(liveFullId)
                for (id in expanded) {
                    val _ = knownObjectIdsByItemId.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }.add(liveFullId)
                }
            }

            if (attachedItemIds.add(resolvedItemId)) {
                wornChanged = true
            }
            var pendingChanged = false
            val basePt = rawPoint and ATTACHMENT_POINT_MASK
            if (basePt > 0) {
                pendingChanged = pendingUnknownPointItemIds.removeAll(expanded)
                tracker.recordFallback(resolvedItemId, basePt)
            }
            if (pendingChanged) {
                syncPendingUnknownPointIds()
            }
        }
        if (wornChanged) {
            syncWornAttachmentIds()
        }

        val readyToComplete = synchronized(transitionLock) {
            val transition = activeTransition ?: return TransitionReconcileResult(completed = false)
            transition.confirmedItemIds.addAll(confirmedIds)
            transition.detachedDuringTransition.removeAll(confirmedIds)
            transition.simulatorDetachedDuringTransition.removeAll(confirmedIds)
            for (id in confirmedIds) {
                transition.detachedObjectIdsByItemId.remove(id)
            }
            transition.confirmedFullIds.addAll(confirmedFulls)
            transition.pendingAppearanceFullIds.removeAll(resolvedFulls)
            transition.pendingAppearanceFullIds.addAll(pendingFulls)
            transition.appearanceAttachmentsReceived = true
            if (selfLocalId != null) {
                harvestLiveSelfAttachments(scene, selfLocalId, expandIds, transition)
            }
            if (isReadyToFinalizeEarly(transition, selfLocalId, expandIds)) {
                activeTransition = null
                _regionTransitionActive.value = false
                transition
            } else {
                null
            }
        } ?: return TransitionReconcileResult(completed = false)

        return finalizeTransition(readyToComplete, scene, selfLocalId, expandIds)
    }

    /**
     * Notify the reconciler that scene objects for the local avatar have been observed in the
     * current region. Completes an active region transition once `AvatarAppearance` has arrived
     * and all pending appearance objects and prior HUDs are confirmed or detached.
     */
    fun onSceneObjectsObserved(
        scene: SceneStore,
        selfId: UUID?,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ): TransitionReconcileResult {
        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId } ?: return TransitionReconcileResult(completed = false)
        val readyToComplete = synchronized(transitionLock) {
            val transition = activeTransition ?: return TransitionReconcileResult(completed = false)
            harvestLiveSelfAttachments(scene, selfLocalId, expandIds, transition)
            if (isReadyToFinalizeEarly(transition, selfLocalId, expandIds)) {
                activeTransition = null
                _regionTransitionActive.value = false
                transition
            } else {
                null
            }
        } ?: return TransitionReconcileResult(completed = false)

        return finalizeTransition(readyToComplete, scene, selfLocalId, expandIds)
    }

    /**
     * Complete an active region transition when the bounded grace window expires for [epoch].
     * Prunes any prior worn attachment not confirmed by the new simulator.
     */
    fun onTransitionGraceTimeout(
        epoch: Long,
        scene: SceneStore,
        selfId: UUID?,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ): TransitionReconcileResult {
        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId }
        val readyToComplete = synchronized(transitionLock) {
            val transition = activeTransition ?: return TransitionReconcileResult(completed = false)
            if (transition.epoch != epoch) return TransitionReconcileResult(completed = false)
            if (selfLocalId != null) {
                harvestLiveSelfAttachments(scene, selfLocalId, expandIds, transition)
            }
            activeTransition = null
            _regionTransitionActive.value = false
            transition
        }
        return finalizeTransition(readyToComplete, scene, selfLocalId, expandIds)
    }

    /** True only while this completed result still belongs to the latest region transition. */
    fun isCurrentCompletedTransition(epoch: Long): Boolean = synchronized(transitionLock) {
        activeTransition == null && transitionEpoch == epoch
    }

    /** Clear all tracked attachment, fallback, optimistic COF, and transition state (connect reset / teardown). */
    fun clearAll() {
        synchronized(transitionLock) {
            transitionEpoch++
            activeTransition = null
            _regionTransitionActive.value = false
        }
        attachedItemIds.clear()
        pendingUnknownPointItemIds.clear()
        tracker.clear()
        pendingWorldAttaches.clear()
        pendingOptimisticCofAdds.clear()
        detachedDuringPendingOptimisticCofAdds.clear()
        pendingDeferredCofRemovalItemIds.clear()
        synchronized(pendingReplaceBatchLock) {
            pendingUnknownPointReplaceBatches.clear()
        }
        knownObjectIdsByItemId.clear()
        knownUnmappedObjectIds.clear()
        synchronized(pausedDetachLock) {
            pausedSimulatorDetachedEvents.clear()
        }
        recentOptimisticCofRemovals.clear()
        recentOptimisticDetaches.clear()
        recentOptimisticDetachedLocalIds.clear()
        syncWornAttachmentIds()
    }

    private fun finalizeTransition(
        transition: RegionTransitionState,
        scene: SceneStore,
        selfLocalId: Long?,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ): TransitionReconcileResult {
        val detachedExpanded = expandIds(transition.detachedDuringTransition)
        val survivingIds = LinkedHashSet<UUID>()
        survivingIds.addAll(expandIds(transition.confirmedItemIds))
        survivingIds.addAll(expandIds(transition.attachedDuringTransition))
        survivingIds.removeAll(detachedExpanded)
        if (survivingIds.isNotEmpty()) {
            pendingDeferredCofRemovalItemIds.removeAll(survivingIds)
        }

        val survivingFullIds = LinkedHashSet<UUID>(transition.confirmedFullIds)
        if (selfLocalId != null) {
            for (root in collectSelfAttachmentRoots(scene, selfLocalId)) {
                survivingFullIds.addAll(collectSubtreeFullIds(scene, root))
                if (root.isTemporaryOnRez) {
                    root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { survivingFullIds.add(it) }
                    continue
                }
                root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { attachItemId ->
                    survivingIds.addAll(expandIds(setOf(attachItemId)))
                }
            }
        }

        val prunedRaw = LinkedHashSet<UUID>()
        for (id in transition.priorWornIds) {
            if (id !in survivingIds) {
                prunedRaw.add(id)
            }
        }
        for (id in detachedExpanded) {
            if (id !in survivingIds) {
                prunedRaw.add(id)
            }
        }
        val prunedExpanded = expandIds(prunedRaw).filterNotTo(LinkedHashSet()) { it in survivingIds }
        val deferredCofRemovalCandidates = expandIds(transition.simulatorDetachedDuringTransition)
            .filterNotTo(LinkedHashSet()) { it in survivingIds }

        val rlvaReleaseIds = LinkedHashSet<UUID>()
        var changed = false
        var pendingChanged = false
        if (prunedExpanded.isNotEmpty()) {
            changed = attachedItemIds.removeAll(prunedExpanded)
            pendingChanged = pendingUnknownPointItemIds.removeAll(prunedExpanded)
            for (id in prunedExpanded) {
                tracker.removeFallback(id)
                pendingOptimisticCofAdds.remove(id)
                val _ = knownObjectIdsByItemId.remove(id)
                val _ = knownUnmappedObjectIds.remove(id)
                rlvaReleaseIds.add(id)
                transition.priorObjectIdsByItemId[id]?.let { objIds ->
                    for (objId in objIds) {
                        if (objId !in survivingFullIds) {
                            rlvaReleaseIds.add(objId)
                        }
                    }
                }
                transition.detachedObjectIdsByItemId[id]?.let { objIds ->
                    for (objId in objIds) {
                        if (objId !in survivingFullIds) {
                            rlvaReleaseIds.add(objId)
                        }
                    }
                }
            }
        }

        for (unmappedFullId in transition.priorUnmappedAttachedFullIds) {
            if (unmappedFullId !in survivingFullIds && unmappedFullId !in survivingIds) {
                val _ = knownUnmappedObjectIds.remove(unmappedFullId)
                rlvaReleaseIds.add(unmappedFullId)
            }
        }

        if (rlvaReleaseIds.isNotEmpty()) {
            onBeforePublishTransitionPrune(rlvaReleaseIds)
        }
        if (changed) {
            syncWornAttachmentIds()
        } else if (pendingChanged) {
            syncPendingUnknownPointIds()
        }

        return TransitionReconcileResult(
            completed = true,
            prunedItemIds = prunedExpanded,
            rlvaReleaseIds = rlvaReleaseIds,
            deferredCofRemovalCandidates = deferredCofRemovalCandidates,
            completedEpoch = transition.epoch,
        )
    }

    private fun isReadyToFinalizeEarly(
        transition: RegionTransitionState,
        selfLocalId: Long?,
        expandIds: (Set<UUID>) -> Set<UUID>,
    ): Boolean {
        if (!transition.appearanceAttachmentsReceived || selfLocalId == null) return false
        if (transition.pendingAppearanceFullIds.isNotEmpty()) return false
        if (transition.priorHudIds.isEmpty()) return true
        val resolvedHudIds = LinkedHashSet<UUID>()
        resolvedHudIds.addAll(expandIds(transition.confirmedItemIds))
        resolvedHudIds.addAll(expandIds(transition.detachedDuringTransition))
        return transition.priorHudIds.all { it in resolvedHudIds }
    }

    private fun harvestLiveSelfAttachments(
        scene: SceneStore,
        selfLocalId: Long,
        expandIds: (Set<UUID>) -> Set<UUID>,
        transition: RegionTransitionState,
    ) {
        for (root in collectSelfAttachmentRoots(scene, selfLocalId)) {
            val subtreeFullIds = collectSubtreeFullIds(scene, root)
            transition.confirmedFullIds.addAll(subtreeFullIds)
            if (root.isTemporaryOnRez) {
                root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                    transition.confirmedFullIds.add(it)
                    transition.pendingAppearanceFullIds.remove(it)
                }
                transition.pendingAppearanceFullIds.removeAll(subtreeFullIds)
                continue
            }
            val attachItemId = root.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
            val expanded = expandIds(setOf(attachItemId))
            pendingDeferredCofRemovalItemIds.removeAll(expanded)
            transition.confirmedItemIds.addAll(expanded)
            transition.detachedDuringTransition.removeAll(expanded)
            transition.simulatorDetachedDuringTransition.removeAll(expanded)
            for (id in expanded) {
                transition.detachedObjectIdsByItemId.remove(id)
            }
            transition.pendingAppearanceFullIds.removeAll(subtreeFullIds)
        }
    }

    private fun collectSelfAttachmentRoots(
        scene: SceneStore,
        selfLocalId: Long,
    ): List<SimObject> {
        val out = ArrayList<SimObject>()
        val seen = HashSet<Long>()
        for (hud in scene.wornHudCandidates(selfLocalId)) {
            if (hud.parentId == selfLocalId && hud.attachmentPoint > 0 && seen.add(hud.localId)) {
                out.add(hud)
            }
        }
        for (obj in scene.bodyAttachmentsOf(selfLocalId)) {
            if (obj.parentId == selfLocalId && obj.attachmentPoint > 0 && seen.add(obj.localId)) {
                out.add(obj)
            }
        }
        return out
    }

    private fun collectSubtreeFullIds(
        scene: SceneStore,
        root: SimObject,
    ): Set<UUID> {
        val out = LinkedHashSet<UUID>()
        for (member in scene.members(root)) {
            member.fullId?.let { out.add(it) }
        }
        return out
    }

    companion object {
        private const val ATTACHMENT_POINT_MASK = 0x7F
        const val DEFAULT_OPTIMISTIC_COF_DEDUP_WINDOW_MS = 10_000L
        const val DEFAULT_WORLD_ATTACH_MATCH_WINDOW_MS = 15_000L
        const val DEFAULT_UNKNOWN_POINT_REPLACE_WINDOW_MS = 15_000L
        const val DEFAULT_REGION_TRANSITION_GRACE_MS = 5_000L
        private const val MAX_PAUSED_DETACH_EVENTS = 512
        private const val MAX_PENDING_REPLACE_BATCHES = 16
    }
}

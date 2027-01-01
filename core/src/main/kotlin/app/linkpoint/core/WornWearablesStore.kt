package app.linkpoint.core

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe store that owns all worn-wearable state, server sync flags, and serial tracking
 * for [ViewerSession].
 *
 * All reads-modify-writes on worn wearables, incoming `AgentWearablesUpdate` applications,
 * COF layer-order reconciliations, disconnect resets, and outgoing `AgentIsNowWearing` packet
 * enqueues are serialized under a single monitor ([wearablesSyncLock]) so:
 * - Concurrent simulator updates, COF reconciliations, and local mutations never drop slot updates.
 * - Outgoing `AgentIsNowWearing` packets always reflect committed snapshots in strict commit order.
 * - Callers outside this store only observe read-only [StateFlow] views and cannot mutate state directly.
 *
 * All lock-held work is strictly in-memory (validation, map copy, serial update, and non-blocking
 * UDP packet enqueue). Suspending network calls, UDP asset uploads, and COF HTTP mutations must
 * run outside this store.
 */
internal class WornWearablesStore {
    /** Action to take when a session finishes connecting and reconciles initial wearable sync state. */
    data class InitialSyncDecision(
        val sendWearablesRequest: Boolean,
        val triggerDeferredWearablesSync: Boolean,
    )

    /** Result of a locked local wearable mutation evaluated inside [mutate]. */
    data class MutationDecision<T>(
        val nextWearables: Map<WearableType, List<WornWearable>>,
        val result: T,
        val commit: Boolean = true,
        val transmit: Boolean = true,
    )

    /** Atomic pre-commit and post-commit snapshot outcome returned by [mutateWithOutcome]. */
    data class MutationOutcome<T>(
        val previousWearables: Map<WearableType, List<WornWearable>>,
        val nextWearables: Map<WearableType, List<WornWearable>>,
        val result: T,
        val committed: Boolean,
    )

    /** Policy controlling how a committed local wearable mutation invalidates Appearance Editor dirty state. */
    sealed interface DirtyAppearanceInvalidationPolicy {
        /**
         * Automatically compute slot invalidations from pre-commit and post-commit wearable
         * snapshots. Non-stackable slots, replaced stackable slots, and fully removed slots clear
         * the entire slot; stackable slots where existing sibling layers survive unchanged (or that
         * are explicitly scoped via [forcedPartialStackableSlots]) clear only the changed `itemIds`
         * plus [extraPartialItemIds].
         */
        data class DiffBased(
            val forcedFullSlots: Set<WearableType> = emptySet(),
            val forcedPartialStackableSlots: Set<WearableType> = emptySet(),
            val extraPartialItemIds: Set<UUID> = emptySet(),
        ) : DirtyAppearanceInvalidationPolicy

        /** Reset all dirty Appearance Editor state and trigger a full draft reset. */
        data object ResetAll : DirtyAppearanceInvalidationPolicy

        /**
         * Explicitly opt out of automatic dirty-slot invalidation (used by Appearance Editor save
         * paths that defer clearing until bake/sync completion and by pure stackable layer reorders).
         */
        data object Preserve : DirtyAppearanceInvalidationPolicy

        companion object {
            /** Build the invalidation policy for wearing a single wearable item. */
            fun forWearItem(
                slot: WearableType,
                replace: Boolean,
                itemIds: Set<UUID>,
            ): DirtyAppearanceInvalidationPolicy = if (!replace && slot.allowsMultipleLayers) {
                DiffBased(
                    forcedPartialStackableSlots = setOf(slot),
                    extraPartialItemIds = itemIds,
                )
            } else {
                DiffBased(forcedFullSlots = setOf(slot))
            }

            /** Build the invalidation policy for wearing or replacing an outfit plan. */
            fun forWearOutfit(
                replace: Boolean,
                touchedSlots: Set<WearableType>,
                appliedStackableItemIds: Set<UUID>,
            ): DirtyAppearanceInvalidationPolicy = if (replace) {
                ResetAll
            } else {
                DiffBased(
                    forcedFullSlots = touchedSlots.filterNotTo(LinkedHashSet()) { it.allowsMultipleLayers },
                    forcedPartialStackableSlots = touchedSlots.filterTo(LinkedHashSet()) { it.allowsMultipleLayers },
                    extraPartialItemIds = appliedStackableItemIds,
                )
            }
        }
    }

    /** Classification of pre-commit vs post-commit wearable snapshots for dirty-slot invalidation. */
    data class DirtySlotDiff(
        val fullSlots: Set<WearableType> = emptySet(),
        val partialStackableSlots: Set<WearableType> = emptySet(),
        val partialRemovedItemIds: Set<UUID> = emptySet(),
    ) {
        val isEmpty: Boolean
            get() = fullSlots.isEmpty() && partialStackableSlots.isEmpty()
    }

    private val _wornWearables = MutableStateFlow<Map<WearableType, List<WornWearable>>>(emptyMap())

    /** Read-only view of currently worn wearables keyed by [WearableType]. */
    val wornWearables: StateFlow<Map<WearableType, List<WornWearable>>> = _wornWearables.asStateFlow()

    private val wearablesSyncLock = Any()
    private var lastAppliedWearablesSerial: Long = -1L

    @Volatile
    private var wearablesSyncedFromServer: Boolean = false

    /** True once the simulator has delivered at least one `AgentWearablesUpdate` for the session. */
    val isSyncedFromServer: Boolean
        get() = wearablesSyncedFromServer

    private val _wearablesSynced = MutableStateFlow(false)

    /** Observable read-only flag reflecting [isSyncedFromServer]. */
    val wearablesSynced: StateFlow<Boolean> = _wearablesSynced.asStateFlow()

    private var initialWearablesSyncPending: Boolean = false
    private var regionSyncPending: Boolean = false
    private val wearableSerial = AtomicLong(1L)

    /** Current committed wearable snapshot. */
    fun snapshot(): Map<WearableType, List<WornWearable>> = _wornWearables.value

    /** Current outgoing wearable serial counter. */
    fun currentSerial(): Long = wearableSerial.get()

    /**
     * Decide whether initial login should send `AgentWearablesRequest` or trigger a deferred
     * legacy appearance sync after an early `AgentWearablesUpdate` arrived before `CONNECTED`.
     */
    fun resolveInitialSyncAction(markRequestSent: () -> Boolean): InitialSyncDecision = synchronized(wearablesSyncLock) {
        when {
            !wearablesSyncedFromServer && markRequestSent() ->
                InitialSyncDecision(sendWearablesRequest = true, triggerDeferredWearablesSync = false)

            initialWearablesSyncPending -> {
                initialWearablesSyncPending = false
                InitialSyncDecision(sendWearablesRequest = false, triggerDeferredWearablesSync = true)
            }

            else ->
                InitialSyncDecision(sendWearablesRequest = false, triggerDeferredWearablesSync = false)
        }
    }

    /** Reset the last applied server serial across region crossings / teleports. */
    fun resetServerSerialForRegionChange() {
        synchronized(wearablesSyncLock) {
            lastAppliedWearablesSerial = -1L
            regionSyncPending = true
        }
    }

    /**
     * Apply an incoming `AgentWearablesUpdate` with [serialNum] under [wearablesSyncLock].
     *
     * Rejects stale serials (`serialNum < lastAppliedWearablesSerial`). Otherwise builds the
     * next wearable map against the latest committed snapshot, advances serials and sync flags,
     * and returns `true` if the caller should immediately trigger legacy appearance sync (on
     * initial login / region-change sync or when the worn wearables actually changed).
     */
    fun applyServerUpdate(
        serialNum: Long,
        isCircuitConnected: Boolean,
        buildWearables: (existing: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
    ): Boolean = synchronized(wearablesSyncLock) {
        if (serialNum < lastAppliedWearablesSerial) {
            return@synchronized false
        }
        val previousWearables = _wornWearables.value
        val isInitialOrRegionSync = !wearablesSyncedFromServer || initialWearablesSyncPending || regionSyncPending
        val nextWearables = buildWearables(previousWearables)
        lastAppliedWearablesSerial = serialNum
        val nextSerial = serialNum + 1L
        val _ = wearableSerial.updateAndGet { cur -> if (nextSerial > cur) nextSerial else cur }
        wearablesSyncedFromServer = true
        _wornWearables.value = nextWearables
        _wearablesSynced.value = true
        val wearablesChanged = hasAppearanceRelevantWearableChange(previousWearables, nextWearables)
        if (isCircuitConnected) {
            initialWearablesSyncPending = false
            regionSyncPending = false
            isInitialOrRegionSync || wearablesChanged
        } else {
            initialWearablesSyncPending = true
            false
        }
    }

    /**
     * Reconcile the current worn wearable layer order against COF under [wearablesSyncLock].
     *
     * Returns `true` if the committed wearable snapshot changed.
     */
    fun reconcileWithCof(
        shouldSkip: () -> Boolean,
        reconcile: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>?,
    ): Boolean {
        if (shouldSkip()) return false
        return synchronized(wearablesSyncLock) {
            if (shouldSkip()) return@synchronized false
            val current = _wornWearables.value
            if (current.isEmpty()) return@synchronized false
            val reconciled = reconcile(current) ?: return@synchronized false
            if (reconciled != current) {
                _wornWearables.value = reconciled
                true
            } else {
                false
            }
        }
    }

    /**
     * Atomically validate and apply a local wearable mutation against the latest committed
     * snapshot under [wearablesSyncLock], returning both pre-commit and post-commit snapshots so
     * callers can perform post-lock dirty-slot invalidation without nesting locks.
     */
    fun <T> mutateWithOutcome(
        transmit: (snapshot: Map<WearableType, List<WornWearable>>) -> Boolean,
        transform: (
            current: Map<WearableType, List<WornWearable>>,
            syncedFromServer: Boolean,
        ) -> MutationDecision<T>,
    ): MutationOutcome<T> = synchronized(wearablesSyncLock) {
        val current = _wornWearables.value
        val decision = transform(current, wearablesSyncedFromServer)
        val shouldCommit = decision.commit &&
            countWornWearables(decision.nextWearables) <= WearableType.MAX_WORN_WEARABLES
        val nextSnapshot = if (shouldCommit) {
            val next = decision.nextWearables
            _wornWearables.value = next
            if (decision.transmit && wearablesSyncedFromServer) {
                if (transmit(next)) {
                    val _ = wearableSerial.getAndIncrement()
                }
            }
            next
        } else {
            current
        }
        MutationOutcome(
            previousWearables = current,
            nextWearables = nextSnapshot,
            result = decision.result,
            committed = shouldCommit,
        )
    }

    /**
     * Atomically validate and apply a local wearable mutation under [wearablesSyncLock], then
     * dispatch [invalidationPolicy] immediately after releasing [wearablesSyncLock] whenever the
     * mutation committed.
     */
    fun <T> commitMutation(
        invalidationPolicy: DirtyAppearanceInvalidationPolicy,
        transmit: (snapshot: Map<WearableType, List<WornWearable>>) -> Boolean,
        onResetAllDirty: () -> Unit,
        onClearDirtySlots: (slots: Set<WearableType>, itemIds: Set<UUID>) -> Unit,
        transform: (
            current: Map<WearableType, List<WornWearable>>,
            syncedFromServer: Boolean,
        ) -> MutationDecision<T>,
    ): T {
        val outcome = mutateWithOutcome(transmit = transmit, transform = transform)
        if (outcome.committed) {
            dispatchDirtyInvalidation(
                before = outcome.previousWearables,
                after = outcome.nextWearables,
                policy = invalidationPolicy,
                onResetAllDirty = onResetAllDirty,
                onClearDirtySlots = onClearDirtySlots,
            )
        }
        return outcome.result
    }

    /**
     * Atomically validate and apply a local wearable mutation against the latest committed
     * snapshot under [wearablesSyncLock].
     *
     * When [MutationDecision.commit] is `true`, updates [_wornWearables] and—if
     * [MutationDecision.transmit] is `true` and [isSyncedFromServer] is `true`—invokes
     * [transmit] while still holding [wearablesSyncLock] so `AgentIsNowWearing` packets are
     * enqueued in strict commit order.
     */
    fun <T> mutate(
        transmit: (snapshot: Map<WearableType, List<WornWearable>>) -> Boolean,
        transform: (
            current: Map<WearableType, List<WornWearable>>,
            syncedFromServer: Boolean,
        ) -> MutationDecision<T>,
    ): T = mutateWithOutcome(transmit = transmit, transform = transform).result

    /**
     * Unconditionally transform the latest committed wearable snapshot under [wearablesSyncLock],
     * publish the result, and invoke [transmit] while holding the lock.
     */
    fun updateAndTransmit(
        transmit: (snapshot: Map<WearableType, List<WornWearable>>) -> Boolean,
        transform: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
    ): Map<WearableType, List<WornWearable>> = mutateWithOutcome(transmit = transmit) { current, _ ->
        val next = transform(current)
        MutationDecision(nextWearables = next, result = next, commit = true, transmit = true)
    }.nextWearables

    /** Atomically clear all wearable state, sync flags, and serials on disconnect / session reset. */
    fun reset() {
        synchronized(wearablesSyncLock) {
            wearablesSyncedFromServer = false
            _wearablesSynced.value = false
            initialWearablesSyncPending = false
            regionSyncPending = false
            lastAppliedWearablesSerial = -1L
            _wornWearables.value = emptyMap()
            wearableSerial.set(1L)
        }
    }

    /** Test-only helper to seed wearable state and sync status without reflection. */
    internal fun seedForTest(
        wearables: Map<WearableType, List<WornWearable>>,
        syncedFromServer: Boolean = true,
    ) {
        synchronized(wearablesSyncLock) {
            wearablesSyncedFromServer = syncedFromServer
            _wearablesSynced.value = syncedFromServer
            _wornWearables.value = wearables
        }
    }

    /** Test-only helper to set the outgoing wearable serial counter without reflection. */
    internal fun setSerialForTest(serial: Long) {
        synchronized(wearablesSyncLock) {
            wearableSerial.set(serial)
        }
    }

    companion object {
        internal fun countWornWearables(wearables: Map<WearableType, List<WornWearable>>): Int {
            var total = 0
            for (layers in wearables.values) {
                total += layers.size
            }
            return total
        }

        private fun hasAppearanceRelevantWearableChange(
            previous: Map<WearableType, List<WornWearable>>,
            next: Map<WearableType, List<WornWearable>>,
        ): Boolean {
            val allSlots = LinkedHashSet<WearableType>(previous.size + next.size).apply {
                val _ = addAll(previous.keys)
                val _ = addAll(next.keys)
            }
            for (slot in allSlots) {
                val prevList = previous[slot].orEmpty()
                val nextList = next[slot].orEmpty()
                if (prevList.size != nextList.size) return true
                for (i in prevList.indices) {
                    val prevItem = prevList[i]
                    val nextItem = nextList[i]
                    if (prevItem.wearableType != nextItem.wearableType ||
                        prevItem.itemId != nextItem.itemId ||
                        prevItem.assetId != nextItem.assetId
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        internal fun dispatchDirtyInvalidation(
            before: Map<WearableType, List<WornWearable>>,
            after: Map<WearableType, List<WornWearable>>,
            policy: DirtyAppearanceInvalidationPolicy,
            onResetAllDirty: () -> Unit,
            onClearDirtySlots: (slots: Set<WearableType>, itemIds: Set<UUID>) -> Unit,
        ) {
            when (policy) {
                DirtyAppearanceInvalidationPolicy.Preserve -> Unit

                DirtyAppearanceInvalidationPolicy.ResetAll -> onResetAllDirty()

                is DirtyAppearanceInvalidationPolicy.DiffBased -> {
                    val diff = computeDirtySlotDiff(
                        before = before,
                        after = after,
                        forcedFullSlots = policy.forcedFullSlots,
                        forcedPartialStackableSlots = policy.forcedPartialStackableSlots,
                        extraPartialItemIds = policy.extraPartialItemIds,
                    )
                    if (diff.fullSlots.isNotEmpty()) {
                        onClearDirtySlots(diff.fullSlots, emptySet())
                    }
                    if (diff.partialStackableSlots.isNotEmpty()) {
                        onClearDirtySlots(diff.partialStackableSlots, diff.partialRemovedItemIds)
                    }
                }
            }
        }

        /**
         * Classify wearable snapshot changes between [before] and [after] into full-slot
         * invalidations and stackable item-ID-scoped partial invalidations.
         */
        fun computeDirtySlotDiff(
            before: Map<WearableType, List<WornWearable>>,
            after: Map<WearableType, List<WornWearable>>,
            forcedFullSlots: Set<WearableType> = emptySet(),
            forcedPartialStackableSlots: Set<WearableType> = emptySet(),
            extraPartialItemIds: Set<UUID> = emptySet(),
        ): DirtySlotDiff {
            val allSlots = LinkedHashSet<WearableType>(
                before.size + after.size + forcedFullSlots.size + forcedPartialStackableSlots.size,
            ).apply {
                addAll(before.keys)
                addAll(after.keys)
                addAll(forcedFullSlots)
                addAll(forcedPartialStackableSlots)
            }
            val fullSlots = LinkedHashSet<WearableType>()
            val partialStackableSlots = LinkedHashSet<WearableType>()
            val partialRemovedItemIds = LinkedHashSet<UUID>()

            for (slot in allSlots) {
                if (slot in forcedFullSlots) {
                    val _ = fullSlots.add(slot)
                    continue
                }
                val beforeLayers = before[slot].orEmpty()
                val afterLayers = after[slot].orEmpty()
                val isForcedPartial = slot.allowsMultipleLayers && slot in forcedPartialStackableSlots
                if (beforeLayers == afterLayers) {
                    if (isForcedPartial) {
                        val _ = partialStackableSlots.add(slot)
                    }
                    continue
                }

                if (slot.allowsMultipleLayers && afterLayers.isNotEmpty()) {
                    val beforeByItemId = beforeLayers.associateBy { it.itemId }
                    val afterByItemId = afterLayers.associateBy { it.itemId }
                    val hasSurvivingUnchanged = beforeLayers.any { layer ->
                        afterByItemId[layer.itemId] == layer
                    }
                    if (hasSurvivingUnchanged || isForcedPartial) {
                        val changedIds = LinkedHashSet<UUID>()
                        for (layer in beforeLayers) {
                            if (layer.itemId !in afterByItemId) {
                                val _ = changedIds.add(layer.itemId)
                            }
                        }
                        for (layer in afterLayers) {
                            val prev = beforeByItemId[layer.itemId]
                            if (prev == null || prev != layer) {
                                val _ = changedIds.add(layer.itemId)
                            }
                        }
                        if (changedIds.isNotEmpty() || isForcedPartial) {
                            val _ = partialStackableSlots.add(slot)
                            val _ = partialRemovedItemIds.addAll(changedIds)
                            continue
                        }
                    }
                }
                val _ = fullSlots.add(slot)
            }

            if (partialStackableSlots.isNotEmpty() && extraPartialItemIds.isNotEmpty()) {
                val _ = partialRemovedItemIds.addAll(extraPartialItemIds)
            }

            return DirtySlotDiff(
                fullSlots = fullSlots,
                partialStackableSlots = partialStackableSlots,
                partialRemovedItemIds = partialRemovedItemIds,
            )
        }
    }
}

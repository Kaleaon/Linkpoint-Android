package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import java.util.UUID

internal fun BodyShapeEditorState.currentHistorySnapshot(): ShapeHistorySnapshot {
    val shapeDraftEntry = draftWearables.entries.firstOrNull { it.key.first == WearableType.SHAPE }
    val shapeDirtyKey = dirtySlots.firstOrNull { it.first == WearableType.SHAPE }
    return ShapeHistorySnapshot(
        shapeParams = copySlotParamBytes(
            from = params,
            into = ByteArray(maxOf(params.size, VisualParams.STANDARD_PARAM_COUNT)),
            slot = WearableType.SHAPE,
        ),
        shapeDraftKey = shapeDraftEntry?.key,
        shapeDraft = shapeDraftEntry?.value,
        shapeDirtyKey = shapeDirtyKey,
    )
}

internal fun BodyShapeEditorState.applyHistorySnapshot(
    target: ShapeHistorySnapshot,
    nextUndoStack: List<ShapeHistorySnapshot>,
    nextRedoStack: List<ShapeHistorySnapshot>,
): BodyShapeEditorState {
    val nextParams = copySlotParamBytes(
        from = target.shapeParams,
        into = padVisualParams(params),
        slot = WearableType.SHAPE,
    )
    val nextDraftWearables = if (target.shapeDraft != null) {
        val shapeKey = target.shapeDraftKey?.takeIf { it.second != null } ?: activeKeyFor(WearableType.SHAPE)
        draftWearables.putCanonical(WearableType.SHAPE, shapeKey, target.shapeDraft)
    } else {
        val savedShapeEntry = savedWearables.entries.firstOrNull { it.key.first == WearableType.SHAPE }
        if (savedShapeEntry != null) {
            val rebuilt = savedShapeEntry.value.withVisualParams(nextParams, VisualParams.EDITABLE_SLIDERS)
            draftWearables.putCanonical(WearableType.SHAPE, savedShapeEntry.key, rebuilt)
        } else {
            draftWearables.filterKeys { it.first != WearableType.SHAPE }
        }
    }
    val nonShapeDirty = dirtySlots.filterNot { it.first == WearableType.SHAPE }.toSet()
    val nextDirtySlots = if (target.shapeDirtyKey != null) {
        val dirtyKey = target.shapeDirtyKey.takeIf { it.second != null } ?: activeKeyFor(WearableType.SHAPE)
        nonShapeDirty + dirtyKey
    } else {
        nonShapeDirty
    }
    return copy(
        params = nextParams,
        draftWearables = nextDraftWearables,
        dirtySlots = nextDirtySlots,
        dirty = nextDirtySlots.isNotEmpty(),
        undoStack = nextUndoStack,
        redoStack = nextRedoStack,
        dragStartSnapshot = null,
        comparingBaseline = false,
        slotRevisions = slotRevisions.bumpRevision(WearableType.SHAPE),
    )
}

internal fun BodyShapeEditorState.bumpRevisionsForReplacedParams(
    previousParams: ByteArray,
    nextParams: ByteArray,
    skipSlots: Set<WearableType> = emptySet(),
): Map<Pair<WearableType, UUID?>, Long> {
    val keysToBump = LinkedHashSet<Pair<WearableType, UUID?>>()
    for (slot in WearableType.entries) {
        if (slot in skipSlots) continue
        if (!slotBytesEqual(previousParams, nextParams, slot)) {
            if (!slot.allowsMultipleLayers) {
                val _ = keysToBump.add(slot to null)
            } else {
                val _ = keysToBump.add(slot to null)
                for (key in slotRevisions.keys) {
                    if (key.first == slot) {
                        val _ = keysToBump.add(key)
                    }
                }
                for (key in savedWearables.keys) {
                    if (key.first == slot) {
                        val _ = keysToBump.add(key)
                    }
                }
                for (key in draftWearables.keys) {
                    if (key.first == slot) {
                        val _ = keysToBump.add(key)
                    }
                }
            }
        }
    }
    return if (keysToBump.isEmpty()) slotRevisions else slotRevisions.bumpAllRevisions(keysToBump)
}

internal fun BodyShapeEditorState.pushHistory(
    stack: List<ShapeHistorySnapshot>,
    snapshot: ShapeHistorySnapshot,
): List<ShapeHistorySnapshot> {
    val next = stack + snapshot
    return if (next.size > BodyShapeEditorState.MAX_HISTORY_STEPS) next.takeLast(BodyShapeEditorState.MAX_HISTORY_STEPS) else next
}

private data class EvictedWearableCaches(
    val wearableLoadStates: Map<Pair<WearableType, UUID?>, WearableLoadState>,
    val savedWearables: Map<Pair<WearableType, UUID?>, LLWearable>,
    val draftWearables: Map<Pair<WearableType, UUID?>, LLWearable>,
    val wearableInvalidationRevision: Long,
    val evictedShape: Boolean,
)

private fun BodyShapeEditorState.evictStaleCleanWearables(
    incoming: ByteArray,
    activeDirtySlots: Set<WearableType>,
): EvictedWearableCaches {
    if (savedWearables.isEmpty() && draftWearables.isEmpty() && wearableLoadStates.isEmpty()) {
        return EvictedWearableCaches(
            wearableLoadStates = wearableLoadStates,
            savedWearables = savedWearables,
            draftWearables = draftWearables,
            wearableInvalidationRevision = wearableInvalidationRevision,
            evictedShape = false,
        )
    }
    val currentBaseline = baselineParams?.let(::padVisualParams)
    fun isStaleCleanSlot(slot: WearableType): Boolean {
        if (slot in activeDirtySlots) return false
        return currentBaseline == null || !slotBytesEqual(currentBaseline, incoming, slot)
    }

    val nextSavedWearables = savedWearables.filterKeys { !isStaleCleanSlot(it.first) }
    val nextDraftWearables = draftWearables.filterKeys { !isStaleCleanSlot(it.first) }
    val nextWearableLoadStates = wearableLoadStates.filter { (key, loadState) ->
        loadState is WearableLoadState.Loading || !isStaleCleanSlot(key.first)
    }
    val evictedAny = nextSavedWearables.size != savedWearables.size ||
        nextDraftWearables.size != draftWearables.size ||
        nextWearableLoadStates.size != wearableLoadStates.size
    val evictedShape = savedWearables.keys.any { it.first == WearableType.SHAPE && it !in nextSavedWearables } ||
        draftWearables.keys.any { it.first == WearableType.SHAPE && it !in nextDraftWearables } ||
        wearableLoadStates.keys.any { it.first == WearableType.SHAPE && it !in nextWearableLoadStates }
    return EvictedWearableCaches(
        wearableLoadStates = nextWearableLoadStates,
        savedWearables = nextSavedWearables,
        draftWearables = nextDraftWearables,
        wearableInvalidationRevision = if (evictedAny) wearableInvalidationRevision + 1L else wearableInvalidationRevision,
        evictedShape = evictedShape,
    )
}

internal fun BodyShapeEditorState.onAppearanceUpdateImpl(appearance: AvatarAppearanceState?): BodyShapeEditorState {
    if (appearance == null || appearance.visualParams.isEmpty()) {
        return this
    }
    if (!hydrated) {
        val incoming = padVisualParams(appearance.visualParams)
        val evicted = evictStaleCleanWearables(incoming = incoming, activeDirtySlots = emptySet())
        val nextSlotRevisions = if (slotRevisions.isEmpty()) {
            slotRevisions
        } else {
            bumpRevisionsForReplacedParams(previousParams = params, nextParams = incoming)
        }
        return copy(
            hydrated = true,
            dirty = false,
            baselineParams = incoming,
            params = incoming.copyOf(),
            lastAppearanceRevision = appearance.revision,
            wearableLoadStates = evicted.wearableLoadStates,
            savedWearables = evicted.savedWearables,
            draftWearables = evicted.draftWearables,
            undoStack = emptyList(),
            redoStack = emptyList(),
            dragStartSnapshot = null,
            comparingBaseline = false,
            morphBlend = BodyShapeMorphBlendState(),
            wearableInvalidationRevision = evicted.wearableInvalidationRevision,
            slotRevisions = nextSlotRevisions,
        )
    }
    if (appearance.revision == lastAppearanceRevision) {
        return this
    }
    val incoming = padVisualParams(appearance.visualParams)
    val currentBaseline = baselineParams?.let(::padVisualParams)
    val currentParams = padVisualParams(params)
    if (!hasAnyDirty) {
        val evicted = evictStaleCleanWearables(incoming = incoming, activeDirtySlots = emptySet())
        val clearShapeHistory = evicted.evictedShape ||
            currentBaseline == null ||
            !slotBytesEqual(currentBaseline, incoming, WearableType.SHAPE) ||
            !slotBytesEqual(currentParams, incoming, WearableType.SHAPE)
        val nextSlotRevisions = bumpRevisionsForReplacedParams(previousParams = params, nextParams = incoming)
        return copy(
            baselineParams = incoming,
            params = incoming.copyOf(),
            lastAppearanceRevision = appearance.revision,
            wearableLoadStates = evicted.wearableLoadStates,
            savedWearables = evicted.savedWearables,
            draftWearables = evicted.draftWearables,
            undoStack = if (clearShapeHistory) emptyList() else undoStack,
            redoStack = if (clearShapeHistory) emptyList() else redoStack,
            dragStartSnapshot = if (clearShapeHistory) null else dragStartSnapshot,
            comparingBaseline = false,
            morphBlend = if (clearShapeHistory) BodyShapeMorphBlendState() else morphBlend,
            wearableInvalidationRevision = evicted.wearableInvalidationRevision,
            slotRevisions = nextSlotRevisions,
        )
    }
    val activeDirtySlots: Set<WearableType> = buildSet {
        for ((slot, _) in dirtySlots) add(slot)
        if (dirty && isEmpty()) add(WearableType.SHAPE)
    }
    val evicted = evictStaleCleanWearables(incoming = incoming, activeDirtySlots = activeDirtySlots)
    val clearShapeHistory = WearableType.SHAPE !in activeDirtySlots && (
        evicted.evictedShape ||
            currentBaseline == null ||
            !slotBytesEqual(currentBaseline, incoming, WearableType.SHAPE) ||
            !slotBytesEqual(currentParams, incoming, WearableType.SHAPE)
        )
    var nextBaseline = incoming.copyOf()
    var nextParams = incoming.copyOf()
    for (dirtySlot in activeDirtySlots) {
        if (currentBaseline != null) {
            nextBaseline = copySlotParamBytes(from = currentBaseline, into = nextBaseline, slot = dirtySlot)
        }
        nextParams = copySlotParamBytes(from = currentParams, into = nextParams, slot = dirtySlot)
    }
    val nextSlotRevisions = bumpRevisionsForReplacedParams(
        previousParams = currentParams,
        nextParams = nextParams,
        skipSlots = activeDirtySlots,
    )
    return copy(
        baselineParams = nextBaseline,
        params = nextParams,
        lastAppearanceRevision = appearance.revision,
        wearableLoadStates = evicted.wearableLoadStates,
        savedWearables = evicted.savedWearables,
        draftWearables = evicted.draftWearables,
        undoStack = if (clearShapeHistory) emptyList() else undoStack,
        redoStack = if (clearShapeHistory) emptyList() else redoStack,
        dragStartSnapshot = if (clearShapeHistory) null else dragStartSnapshot,
        comparingBaseline = if (clearShapeHistory) false else comparingBaseline,
        morphBlend = if (clearShapeHistory) BodyShapeMorphBlendState() else morphBlend,
        wearableInvalidationRevision = evicted.wearableInvalidationRevision,
        slotRevisions = nextSlotRevisions,
    )
}

internal fun BodyShapeEditorState.onSlotsInvalidatedImpl(
    slots: Set<WearableType>,
    appearance: AvatarAppearanceState? = null,
    itemIds: Set<UUID> = emptySet(),
): BodyShapeEditorState {
    if (slots.isEmpty()) return this
    fun shouldDrop(key: Pair<WearableType, UUID?>): Boolean {
        val (slot, itemId) = key
        if (slot !in slots) return false
        if (itemIds.isEmpty() || !slot.allowsMultipleLayers) return true
        return itemId == null || itemId in itemIds
    }

    val nextLoadStates = wearableLoadStates.filterKeys { !shouldDrop(it) }
    val nextSaved = savedWearables.filterKeys { !shouldDrop(it) }
    val nextDrafts = draftWearables.filterKeys { !shouldDrop(it) }
    val nextDirtySlots = dirtySlots.filterNot { shouldDrop(it) }.toSet()
    val nextLayerOrder = wornLayerOrder.mapNotNull { (slot, ids) ->
        if (slot !in slots) {
            slot to ids
        } else {
            val remaining = ids.filterNot { id -> shouldDrop(slot to id) }
            if (remaining.isEmpty()) null else slot to remaining
        }
    }.toMap()
    val nextActiveLayerIds = activeLayerIds.filterNot { (slot, activeId) ->
        shouldDrop(slot to activeId)
    }

    val shapeInvalidated = WearableType.SHAPE in slots
    val nextDirty = nextDirtySlots.isNotEmpty() || (dirty && dirtySlots.isEmpty() && !shapeInvalidated)

    val baseParams = baselineParams?.let(::padVisualParams)
    var nextBaseline = baseParams
    var nextParams = padVisualParams(params)
    for (slot in slots) {
        if (slot.allowsMultipleLayers) {
            if (nextBaseline != null) {
                nextBaseline = projectStackableBaseline(
                    slot = slot,
                    currentBaseline = nextBaseline,
                    savedMap = nextSaved,
                    orderMap = nextLayerOrder,
                )
            }
            nextParams = projectStackableParams(
                slot = slot,
                currentParams = nextParams,
                slotBaseParams = nextBaseline ?: baseParams,
                savedMap = nextSaved,
                draftMap = nextDrafts,
                dirtyKeys = nextDirtySlots,
                orderMap = nextLayerOrder,
            )
        } else if (baseParams != null) {
            nextParams = copySlotParamBytes(from = baseParams, into = nextParams, slot = slot)
        }
    }

    val keysToBump = buildSet {
        for (slot in slots) {
            if (!slot.allowsMultipleLayers) {
                add(slot to null)
            } else if (itemIds.isNotEmpty()) {
                for (id in itemIds) add(slot to id)
            } else {
                add(slot to null)
            }
        }
        for (key in slotRevisions.keys) {
            if (shouldDrop(key)) add(key)
        }
        for (key in dirtySlots) {
            if (shouldDrop(key)) add(key)
        }
        for (key in draftWearables.keys) {
            if (shouldDrop(key)) add(key)
        }
        for (key in savedWearables.keys) {
            if (shouldDrop(key)) add(key)
        }
    }
    val invalidated = copy(
        baselineParams = nextBaseline,
        params = nextParams,
        dirty = nextDirty,
        dirtySlots = nextDirtySlots,
        wearableLoadStates = nextLoadStates,
        savedWearables = nextSaved,
        draftWearables = nextDrafts,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
        syncPending = if (shapeInvalidated) false else syncPending,
        syncSaveAsNewPending = if (shapeInvalidated) false else syncSaveAsNewPending,
        shapeSyncRetryRequest = if (shapeInvalidated) null else shapeSyncRetryRequest,
        undoStack = if (shapeInvalidated) emptyList() else undoStack,
        redoStack = if (shapeInvalidated) emptyList() else redoStack,
        dragStartSnapshot = if (shapeInvalidated) null else dragStartSnapshot,
        comparingBaseline = if (shapeInvalidated || !nextDirty) false else comparingBaseline,
        morphBlend = if (shapeInvalidated) BodyShapeMorphBlendState() else morphBlend,
        slotRevisions = slotRevisions.bumpAllRevisions(keysToBump),
    )
    return if (appearance != null && appearance.visualParams.isNotEmpty() && (!hydrated || appearance.revision != lastAppearanceRevision)) {
        invalidated.onAppearanceUpdate(appearance)
    } else {
        invalidated
    }
}

internal fun BodyShapeEditorState.activeKeyFor(slot: WearableType, itemId: UUID? = null): Pair<WearableType, UUID?> {
    if (itemId != null) return slot to itemId
    if (slot.allowsMultipleLayers) return slot to null
    return draftWearables.keys.firstOrNull { it.first == slot && it.second != null }
        ?: savedWearables.keys.firstOrNull { it.first == slot && it.second != null }
        ?: wearableLoadStates.keys.firstOrNull { it.first == slot && it.second != null }
        ?: dirtySlots.firstOrNull { it.first == slot && it.second != null }
        ?: draftWearables.keys.firstOrNull { it.first == slot }
        ?: savedWearables.keys.firstOrNull { it.first == slot }
        ?: wearableLoadStates.keys.firstOrNull { it.first == slot }
        ?: dirtySlots.firstOrNull { it.first == slot }
        ?: (slot to null)
}

internal fun <V> Map<Pair<WearableType, UUID?>, V>.putCanonical(
    slot: WearableType,
    key: Pair<WearableType, UUID?>,
    value: V,
): Map<Pair<WearableType, UUID?>, V> = if (!slot.allowsMultipleLayers) {
    filterKeys { it.first != slot } + (key to value)
} else {
    this + (key to value)
}

internal fun <V> Map<Pair<WearableType, UUID?>, V>.removeSlotKey(
    slot: WearableType,
    key: Pair<WearableType, UUID?>,
): Map<Pair<WearableType, UUID?>, V> = if (!slot.allowsMultipleLayers) {
    filterKeys { it.first != slot }
} else {
    this - key
}

internal fun Set<Pair<WearableType, UUID?>>.addCanonical(
    slot: WearableType,
    key: Pair<WearableType, UUID?>,
): Set<Pair<WearableType, UUID?>> = if (!slot.allowsMultipleLayers) {
    filterNot { it.first == slot }.toSet() + key
} else {
    this + key
}

internal fun Set<Pair<WearableType, UUID?>>.removeSlotKey(
    slot: WearableType,
    key: Pair<WearableType, UUID?>,
): Set<Pair<WearableType, UUID?>> = if (!slot.allowsMultipleLayers) {
    filterNot { it.first == slot }.toSet()
} else {
    this - key
}

internal fun BodyShapeEditorState.onSyncedToGridImpl(
    shapeItemId: UUID? = null,
    shapeName: String? = null,
    ownerId: UUID? = null,
    savedAsNew: Boolean = false,
): BodyShapeEditorState {
    val remainingDirty = dirtySlots.filterNot { it.first == WearableType.SHAPE }.toSet()
    val nextBaseline = if (remainingDirty.isEmpty()) {
        params.copyOf()
    } else {
        copySlotParamBytes(
            from = params,
            into = padVisualParams(baselineParams ?: VisualParams.defaultParams()),
            slot = WearableType.SHAPE,
        )
    }
    val previousShapeKey = activeKeyFor(WearableType.SHAPE)
    val targetShapeKey = if (shapeItemId != null) WearableType.SHAPE to shapeItemId else previousShapeKey
    val activeShape = activeWearableFor(WearableType.SHAPE, targetShapeKey.second)
        ?: activeWearableFor(WearableType.SHAPE, previousShapeKey.second)
    val promotedAsNewCopy = savedAsNew || syncSaveAsNewPending || (
        shapeItemId != null &&
            previousShapeKey.second != null &&
            shapeItemId != previousShapeKey.second
        )
    val syncedShape = activeShape?.let { shape ->
        if (promotedAsNewCopy) {
            shape.asOwnedEditableCopy(
                newName = shapeName,
                ownerId = ownerId ?: WearablePermissions.NULL_UUID,
            )
        } else {
            shape
        }
    }
    val nextLoadStates = if (syncedShape != null) {
        wearableLoadStates.putCanonical(WearableType.SHAPE, targetShapeKey, WearableLoadState.Loaded(syncedShape))
    } else {
        wearableLoadStates.filterKeys { it.first != WearableType.SHAPE || it == targetShapeKey }
    }
    val nextSaved = if (syncedShape != null) {
        savedWearables.putCanonical(WearableType.SHAPE, targetShapeKey, syncedShape)
    } else {
        savedWearables.filterKeys { it.first != WearableType.SHAPE || it == targetShapeKey }
    }
    val nextDrafts = if (syncedShape != null) {
        draftWearables.putCanonical(WearableType.SHAPE, targetShapeKey, syncedShape)
    } else {
        draftWearables.filterKeys { it.first != WearableType.SHAPE || it == targetShapeKey }
    }
    return copy(
        baselineParams = nextBaseline,
        dirty = remainingDirty.isNotEmpty(),
        dirtySlots = remainingDirty,
        syncPending = false,
        syncSaveAsNewPending = false,
        shapeSyncRetryRequest = null,
        undoStack = emptyList(),
        redoStack = emptyList(),
        dragStartSnapshot = null,
        comparingBaseline = false,
        morphBlend = BodyShapeMorphBlendState(),
        wearableLoadStates = nextLoadStates,
        savedWearables = nextSaved,
        draftWearables = nextDrafts,
        slotRevisions = slotRevisions.bumpRevision(WearableType.SHAPE),
    )
}

internal fun BodyShapeEditorState.onSyncStartedImpl(
    saveAsNew: Boolean = false,
    newShapeName: String? = null,
): BodyShapeEditorState = copy(
    syncPending = true,
    syncSaveAsNewPending = saveAsNew,
    shapeSyncRetryRequest = ShapeSyncRetryRequest(
        saveAsNew = saveAsNew,
        newShapeName = if (saveAsNew) newShapeName else null,
    ),
)

internal fun BodyShapeEditorState.onSyncFinishedWithErrorImpl(): BodyShapeEditorState = copy(
    syncPending = false,
    syncSaveAsNewPending = false,
)

/**
 * Reconcile grid sync progress from [AppearanceSyncState].
 * Keeps [dirty] active on `Uploading`, `Baking`, or pre-upload `Failed`, and reconciles the
 * saved draft via [onSyncedToGrid] when [AppearanceSyncState.Succeeded] or a post-upload
 * rebake failure (`Failed(persisted = true)`) is observed for an in-flight sync.
 */
internal fun BodyShapeEditorState.onSyncStateChangedImpl(
    syncState: AppearanceSyncState,
    shapeItemId: UUID? = null,
    shapeName: String? = null,
    ownerId: UUID? = null,
    savedAsNew: Boolean = false,
): BodyShapeEditorState = when (syncState) {
    is AppearanceSyncState.Succeeded -> if (syncPending) {
        onSyncedToGrid(
            shapeItemId = shapeItemId,
            shapeName = shapeName,
            ownerId = ownerId,
            savedAsNew = savedAsNew,
        )
    } else if (shapeSyncRetryRequest != null) {
        copy(shapeSyncRetryRequest = null)
    } else {
        this
    }

    is AppearanceSyncState.Failed -> if (syncPending) {
        if (syncState.persisted) {
            onSyncedToGrid(
                shapeItemId = shapeItemId,
                shapeName = shapeName,
                ownerId = ownerId,
                savedAsNew = savedAsNew,
            )
        } else {
            copy(syncPending = false, syncSaveAsNewPending = false)
        }
    } else if (syncState.persisted && shapeSyncRetryRequest != null) {
        copy(shapeSyncRetryRequest = null)
    } else {
        this
    }

    is AppearanceSyncState.Idle -> if (syncPending) {
        copy(
            syncPending = false,
            syncSaveAsNewPending = false,
            shapeSyncRetryRequest = null,
        )
    } else {
        this
    }

    is AppearanceSyncState.Uploading, is AppearanceSyncState.Baking -> this
}

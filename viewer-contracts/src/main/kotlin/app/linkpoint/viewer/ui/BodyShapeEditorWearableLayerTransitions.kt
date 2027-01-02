package app.linkpoint.viewer.ui

import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Select the active layer for a stackable [slot] (and optionally update its canonical worn
 * [layerOrder]), immediately re-projecting [params] so cached layer chip switches refresh the
 * live 3D preview without waiting for a slider move or network fetch.
 */
internal fun BodyShapeEditorState.onActiveLayerSelectedImpl(
    slot: WearableType,
    itemId: UUID?,
    layerOrder: List<UUID?>? = null,
): BodyShapeEditorState {
    if (!slot.allowsMultipleLayers) return this
    val nextLayerOrder = withLayerOrder(
        orderMap = wornLayerOrder,
        slot = slot,
        itemId = itemId,
        explicitOrder = layerOrder,
    )
    val nextActiveLayerIds = activeLayerIds + (slot to itemId)
    val baseParams = baselineParams?.let(::padVisualParams)
    val nextBaseline = if (baseParams != null) {
        projectStackableBaseline(
            slot = slot,
            currentBaseline = baseParams,
            savedMap = savedWearables,
            orderMap = nextLayerOrder,
        )
    } else {
        baselineParams
    }
    val key = slot to itemId
    val hasLoadedLayer = key in draftWearables || key in savedWearables
    val nextParams = if (hasLoadedLayer) {
        projectStackableParams(
            slot = slot,
            slotBaseParams = nextBaseline ?: baseParams,
            orderMap = nextLayerOrder,
            preferredActiveKey = key,
        )
    } else {
        params
    }
    return copy(
        baselineParams = nextBaseline,
        params = nextParams,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
    )
}

/**
 * Update canonical worn layer ordering for stackable slots whose ordered item IDs changed,
 * re-projecting [baselineParams] and [params] in the new order while preserving [dirtySlots],
 * [draftWearables], and [activeLayerIds].
 */
internal fun BodyShapeEditorState.onWornLayerOrdersChangedImpl(
    updatedOrders: Map<WearableType, List<UUID?>>,
): BodyShapeEditorState {
    if (updatedOrders.isEmpty()) return this
    val nextLayerOrder = LinkedHashMap(wornLayerOrder)
    val changedSlots = LinkedHashSet<WearableType>()
    for ((slot, rawOrder) in updatedOrders) {
        if (!slot.allowsMultipleLayers) continue
        val normalized = rawOrder.distinct()
        val previous = wornLayerOrder[slot]
        if (normalized.isEmpty()) {
            if (previous != null) {
                val _ = nextLayerOrder.remove(slot)
                val _ = changedSlots.add(slot)
            }
        } else if (previous != normalized) {
            nextLayerOrder[slot] = normalized
            val _ = changedSlots.add(slot)
        }
    }
    if (changedSlots.isEmpty()) return this

    val baseParams = baselineParams?.let(::padVisualParams)
    var nextBaseline = baseParams
    var nextParams = padVisualParams(params)
    for (slot in changedSlots) {
        if (nextBaseline != null) {
            nextBaseline = projectStackableBaseline(
                slot = slot,
                currentBaseline = nextBaseline,
                savedMap = savedWearables,
                orderMap = nextLayerOrder,
            )
        }
        val hasLoadedLayer = savedWearables.keys.any { it.first == slot } ||
            draftWearables.keys.any { it.first == slot }
        if (hasLoadedLayer) {
            nextParams = projectStackableParams(
                slot = slot,
                currentParams = nextParams,
                slotBaseParams = nextBaseline ?: baseParams,
                orderMap = nextLayerOrder,
            )
        }
    }
    return copy(
        baselineParams = nextBaseline,
        params = nextParams,
        wornLayerOrder = nextLayerOrder,
    )
}

internal fun BodyShapeEditorState.onWearableLoadingImpl(slot: WearableType, itemId: UUID? = null): BodyShapeEditorState {
    val key = slot to itemId
    return copy(
        wearableLoadStates = wearableLoadStates.putCanonical(slot, key, WearableLoadState.Loading),
    )
}

internal fun BodyShapeEditorState.onWearableLoadedImpl(
    slot: WearableType,
    wearable: LLWearable,
    itemId: UUID? = null,
    layerOrder: List<UUID?>? = null,
): BodyShapeEditorState {
    val key = slot to itemId
    val baseParams = baselineParams ?: params
    val hasMatchingDirtyDraft = if (!slot.allowsMultipleLayers) {
        dirtySlots.any { (dirtySlot, dirtyItemId) ->
            dirtySlot == slot && (itemId == null || dirtyItemId == null || dirtyItemId == itemId)
        }
    } else {
        key in dirtySlots
    }
    val replacedDifferentItem = !slot.allowsMultipleLayers &&
        itemId != null &&
        !hasMatchingDirtyDraft &&
        dirtySlots.any { (dirtySlot, dirtyItemId) ->
            dirtySlot == slot && dirtyItemId != null && dirtyItemId != itemId
        }
    val existingDraft = if (!slot.allowsMultipleLayers) {
        draftWearables[key]
            ?: draftWearables.entries.firstOrNull { (draftKey, _) ->
                draftKey.first == slot && (itemId == null || draftKey.second == null || draftKey.second == itemId)
            }?.value
    } else {
        draftWearables[key]
    }
    val resolvedDraft = if (hasMatchingDirtyDraft) {
        existingDraft ?: wearable.withSlotVisualParams(params, slot)
    } else {
        wearable
    }
    val nextDirtySlots = when {
        hasMatchingDirtyDraft -> dirtySlots.addCanonical(slot, key)
        replacedDifferentItem -> dirtySlots.filterNot { it.first == slot }.toSet()
        else -> dirtySlots
    }
    val nextSaved = savedWearables.putCanonical(slot, key, wearable)
    val nextDrafts = draftWearables.putCanonical(slot, key, resolvedDraft)
    val nextLoadStates = wearableLoadStates.putCanonical(slot, key, WearableLoadState.Loaded(wearable))
    val slotHasDirtyLayer = nextDirtySlots.any { it.first == slot }

    if (slot.allowsMultipleLayers) {
        val nextLayerOrder = withLayerOrder(
            orderMap = wornLayerOrder,
            slot = slot,
            itemId = itemId,
            explicitOrder = layerOrder,
        )
        val existingActiveId = activeLayerIds[slot]
        val existingActiveKey = if (slot in activeLayerIds) slot to existingActiveId else null
        val keepExistingActive = existingActiveKey != null &&
            (existingActiveKey in nextDirtySlots || existingActiveKey in nextSaved || existingActiveKey in nextDrafts)
        val nextActiveKey = if (keepExistingActive) existingActiveKey else key
        val nextActiveLayerIds = activeLayerIds + (slot to nextActiveKey.second)
        val nextBaseline = projectStackableBaseline(
            slot = slot,
            currentBaseline = baseParams,
            savedMap = nextSaved,
            orderMap = nextLayerOrder,
        )
        val preferredKey = when {
            nextActiveKey == key -> key
            nextActiveKey in nextDirtySlots -> nextActiveKey
            else -> null
        }
        val nextParams = projectStackableParams(
            slot = slot,
            currentParams = if (nextDirtySlots.isEmpty()) nextBaseline else params,
            slotBaseParams = nextBaseline,
            savedMap = nextSaved,
            draftMap = nextDrafts,
            dirtyKeys = nextDirtySlots,
            orderMap = nextLayerOrder,
            preferredActiveKey = preferredKey,
        )
        val replacedLayerParams = !hasMatchingDirtyDraft &&
            (!slotBytesEqual(params, nextParams, slot) || draftWearables[key] != resolvedDraft)
        return copy(
            hydrated = true,
            baselineParams = nextBaseline,
            params = nextParams,
            dirty = nextDirtySlots.isNotEmpty(),
            dirtySlots = nextDirtySlots,
            wearableLoadStates = nextLoadStates,
            savedWearables = nextSaved,
            draftWearables = nextDrafts,
            activeLayerIds = nextActiveLayerIds,
            wornLayerOrder = nextLayerOrder,
            slotRevisions = if (replacedLayerParams) slotRevisions.bumpRevision(slot, key.second) else slotRevisions,
        )
    }

    val synced = VisualParams.projectWearableSlot(baseParams, slot, wearable)
    val nextParams = when {
        nextDirtySlots.isEmpty() -> synced.copyOf()
        !slotHasDirtyLayer -> VisualParams.projectWearableSlot(params, slot, wearable)
        else -> params
    }
    val replacedSlotParams = replacedDifferentItem || (!slotHasDirtyLayer && !slotBytesEqual(params, nextParams, slot))
    return copy(
        hydrated = true,
        baselineParams = synced,
        params = nextParams,
        dirty = nextDirtySlots.isNotEmpty(),
        dirtySlots = nextDirtySlots,
        wearableLoadStates = nextLoadStates,
        savedWearables = nextSaved,
        draftWearables = nextDrafts,
        slotRevisions = if (replacedSlotParams) slotRevisions.bumpRevision(slot) else slotRevisions,
    )
}

internal fun BodyShapeEditorState.onWearableLoadFailedImpl(slot: WearableType, reason: String? = null, itemId: UUID? = null): BodyShapeEditorState {
    val key = slot to itemId
    val slotDirty = isSlotDirty(slot, itemId)
    return copy(
        wearableLoadStates = wearableLoadStates.putCanonical(slot, key, WearableLoadState.LoadFailed(reason)),
        savedWearables = savedWearables.removeSlotKey(slot, key),
        draftWearables = if (slotDirty) draftWearables else draftWearables.removeSlotKey(slot, key),
    )
}

internal fun BodyShapeEditorState.onWearableEditedImpl(
    slot: WearableType,
    nextWearable: LLWearable?,
    nextParams: ByteArray,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val key = slot to itemId
    val loadState = loadStateFor(slot, itemId)
    if (nextWearable == null &&
        (
            loadState is WearableLoadState.Loading ||
                loadState is WearableLoadState.LoadFailed
            )
    ) {
        return this
    }
    val nextDirtySlots = dirtySlots.addCanonical(slot, key)
    val nextDraftWearables = if (nextWearable != null) {
        draftWearables.putCanonical(slot, key, nextWearable)
    } else {
        draftWearables
    }
    val nextActiveLayerIds = if (slot.allowsMultipleLayers) activeLayerIds + (slot to itemId) else activeLayerIds
    val nextLayerOrder = if (slot.allowsMultipleLayers) {
        withLayerOrder(wornLayerOrder, slot, itemId)
    } else {
        wornLayerOrder
    }
    val projectedParams = if (slot.allowsMultipleLayers &&
        nextWearable != null &&
        hasParameterizedWearableForSlot(slot, savedWearables, nextDraftWearables)
    ) {
        projectStackableParams(
            slot = slot,
            currentParams = nextParams,
            draftMap = nextDraftWearables,
            dirtyKeys = nextDirtySlots,
            orderMap = nextLayerOrder,
            preferredActiveKey = key,
        )
    } else {
        nextParams
    }
    return copy(
        params = projectedParams,
        dirty = true,
        dirtySlots = nextDirtySlots,
        draftWearables = nextDraftWearables,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
        redoStack = if (slot == WearableType.SHAPE) emptyList() else redoStack,
        comparingBaseline = false,
        slotRevisions = slotRevisions.bumpRevision(slot, itemId),
    )
}

/**
 * Atomically update all three RGB tint parameters for the active [slot]/[itemId] layer.
 * Projects wire bytes only when the wearable's [app.linkpoint.core.scene.WearableTintSpec]
 * has canonical `group="0"` wire indices; leaves [params] untouched for wearable-only types
 * (`TATTOO`, `UNIVERSAL`).
 */
internal fun BodyShapeEditorState.onWearableTintChangedImpl(
    slot: WearableType,
    red: Float,
    green: Float,
    blue: Float,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val spec = VisualParams.tintSpecFor(slot) ?: return this
    val resolvedItemId = if (slot.allowsMultipleLayers && itemId == null) activeLayerIds[slot] else itemId
    val key = activeKeyFor(slot, resolvedItemId)
    val active = activeWearableFor(slot, key.second) ?: return this
    val nextWearable = active.withTint(red, green, blue)
    if (nextWearable == active) return copy(comparingBaseline = false)

    val nextDraftWearables = draftWearables.putCanonical(slot, key, nextWearable)
    val saved = savedWearables[key]
    val layerDirty = saved == null || nextWearable != saved
    val nextDirtySlots = if (layerDirty) {
        dirtySlots.addCanonical(slot, key)
    } else {
        dirtySlots.removeSlotKey(slot, key)
    }
    val nextActiveLayerIds = if (slot.allowsMultipleLayers) activeLayerIds + (slot to key.second) else activeLayerIds
    val nextLayerOrder = if (slot.allowsMultipleLayers) {
        withLayerOrder(wornLayerOrder, slot, key.second)
    } else {
        wornLayerOrder
    }
    val nextParams = if (spec.hasWireParams) {
        if (slot.allowsMultipleLayers) {
            projectStackableParams(
                slot = slot,
                draftMap = nextDraftWearables,
                dirtyKeys = nextDirtySlots,
                orderMap = nextLayerOrder,
                preferredActiveKey = key,
            )
        } else {
            VisualParams.writeTint(params, spec, red, green, blue)
        }
    } else {
        params
    }
    return copy(
        params = nextParams,
        dirty = nextDirtySlots.isNotEmpty(),
        dirtySlots = nextDirtySlots,
        draftWearables = nextDraftWearables,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
        comparingBaseline = false,
        slotRevisions = slotRevisions.bumpRevision(slot, key.second),
    )
}

/**
 * Reset the active [slot]/[itemId] layer's RGB tint: restores the saved baseline tint if the
 * current draft differs from the saved wearable, otherwise resets a non-white tint to default
 * white (`#FFFFFF`).
 */
internal fun BodyShapeEditorState.onResetWearableTintImpl(
    slot: WearableType,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val spec = VisualParams.tintSpecFor(slot) ?: return this
    val resolvedItemId = if (slot.allowsMultipleLayers && itemId == null) activeLayerIds[slot] else itemId
    val key = activeKeyFor(slot, resolvedItemId)
    val active = activeWearableFor(slot, key.second) ?: return this
    val saved = savedWearables[key]

    fun quantizedByte(channel: Float): Int = (channel.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    fun sameQuantizedTint(a: Triple<Float, Float, Float>, b: Triple<Float, Float, Float>): Boolean = quantizedByte(a.first) == quantizedByte(b.first) &&
        quantizedByte(a.second) == quantizedByte(b.second) &&
        quantizedByte(a.third) == quantizedByte(b.third)

    val activeTint = AvatarLayerCompositor.extractWearableTint(slot, active.parameters)
    val savedTint = saved?.let { AvatarLayerCompositor.extractWearableTint(slot, it.parameters) }
        ?: Triple(1f, 1f, 1f)
    val whiteTint = Triple(1f, 1f, 1f)

    val nextWearable = when {
        saved != null && !sameQuantizedTint(activeTint, savedTint) -> {
            val nextMap = LinkedHashMap(active.parameters)
            for (paramId in intArrayOf(spec.redParamId, spec.greenParamId, spec.blueParamId)) {
                val savedVal = saved.parameters[paramId]
                if (savedVal != null) {
                    nextMap[paramId] = savedVal
                } else {
                    val _ = nextMap.remove(paramId)
                }
            }
            active.copy(parameters = nextMap)
        }

        !sameQuantizedTint(activeTint, whiteTint) -> active.withTint(1f, 1f, 1f)

        else -> return copy(comparingBaseline = false)
    }
    val nextDraftWearables = draftWearables.putCanonical(slot, key, nextWearable)
    val layerDirty = saved == null || nextWearable != saved
    val nextDirtySlots = if (layerDirty) {
        dirtySlots.addCanonical(slot, key)
    } else {
        dirtySlots.removeSlotKey(slot, key)
    }
    val nextActiveLayerIds = if (slot.allowsMultipleLayers) activeLayerIds + (slot to key.second) else activeLayerIds
    val nextLayerOrder = if (slot.allowsMultipleLayers) {
        withLayerOrder(wornLayerOrder, slot, key.second)
    } else {
        wornLayerOrder
    }
    val nextParams = if (spec.hasWireParams) {
        if (slot.allowsMultipleLayers) {
            projectStackableParams(
                slot = slot,
                draftMap = nextDraftWearables,
                dirtyKeys = nextDirtySlots,
                orderMap = nextLayerOrder,
                preferredActiveKey = key,
            )
        } else {
            val (r, g, b) = AvatarLayerCompositor.extractWearableTint(slot, nextWearable.parameters)
            VisualParams.writeTint(params, spec, r, g, b)
        }
    } else {
        params
    }
    return copy(
        params = nextParams,
        dirty = nextDirtySlots.isNotEmpty(),
        dirtySlots = nextDirtySlots,
        draftWearables = nextDraftWearables,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
        comparingBaseline = false,
        slotRevisions = slotRevisions.bumpRevision(slot, key.second),
    )
}

internal fun BodyShapeEditorState.onWearableSavedImpl(
    slot: WearableType,
    savedWearable: LLWearable?,
    itemId: UUID? = null,
    newItemId: UUID? = itemId,
): BodyShapeEditorState {
    val oldKey = slot to itemId
    val targetKey = slot to (newItemId ?: itemId)
    val remainingDirty = if (!slot.allowsMultipleLayers) {
        dirtySlots.filterNot { it.first == slot }.toSet()
    } else {
        dirtySlots - oldKey - targetKey
    }
    val currentBaseline = padVisualParams(baselineParams ?: VisualParams.defaultParams())
    val hasDirtySibling = slot.allowsMultipleLayers && remainingDirty.any { it.first == slot }
    val nextLoadStates = if (savedWearable != null) {
        if (!slot.allowsMultipleLayers) {
            wearableLoadStates.putCanonical(slot, targetKey, WearableLoadState.Loaded(savedWearable))
        } else {
            (if (oldKey != targetKey) wearableLoadStates - oldKey else wearableLoadStates) +
                (targetKey to WearableLoadState.Loaded(savedWearable))
        }
    } else if (!slot.allowsMultipleLayers) {
        wearableLoadStates.filterKeys { it.first != slot || it == targetKey }
    } else if (oldKey != targetKey) {
        wearableLoadStates - oldKey
    } else {
        wearableLoadStates
    }
    val nextSaved = if (savedWearable != null) {
        if (!slot.allowsMultipleLayers) {
            savedWearables.putCanonical(slot, targetKey, savedWearable)
        } else {
            (if (oldKey != targetKey) savedWearables - oldKey else savedWearables) + (targetKey to savedWearable)
        }
    } else if (!slot.allowsMultipleLayers) {
        savedWearables.filterKeys { it.first != slot || it == targetKey }
    } else if (oldKey != targetKey) {
        savedWearables - oldKey
    } else {
        savedWearables
    }
    val nextDrafts = if (savedWearable != null) {
        if (!slot.allowsMultipleLayers) {
            draftWearables.putCanonical(slot, targetKey, savedWearable)
        } else {
            (if (oldKey != targetKey) draftWearables - oldKey else draftWearables) + (targetKey to savedWearable)
        }
    } else if (!slot.allowsMultipleLayers) {
        draftWearables.filterKeys { it.first != slot || it == targetKey }
    } else if (oldKey != targetKey) {
        draftWearables - oldKey
    } else {
        draftWearables
    }
    val nextLayerOrder = if (slot.allowsMultipleLayers) {
        withLayerOrder(
            orderMap = wornLayerOrder,
            slot = slot,
            itemId = targetKey.second,
            replaceItemId = if (oldKey != targetKey) itemId else null,
        )
    } else {
        wornLayerOrder
    }
    val nextActiveLayerIds = if (slot.allowsMultipleLayers && activeLayerIds[slot] == itemId) {
        activeLayerIds + (slot to targetKey.second)
    } else {
        activeLayerIds
    }
    val nextBaseline = if (slot.allowsMultipleLayers && savedWearable != null) {
        projectStackableBaseline(
            slot = slot,
            currentBaseline = currentBaseline,
            savedMap = nextSaved,
            orderMap = nextLayerOrder,
        )
    } else if (savedWearable != null) {
        VisualParams.projectWearableSlot(currentBaseline, slot, savedWearable)
    } else {
        if (hasDirtySibling) {
            currentBaseline
        } else {
            copySlotParamBytes(from = params, into = currentBaseline, slot = slot)
        }
    }
    val nextParams = if (slot.allowsMultipleLayers && savedWearable != null) {
        projectStackableParams(
            slot = slot,
            slotBaseParams = nextBaseline,
            savedMap = nextSaved,
            draftMap = nextDrafts,
            dirtyKeys = remainingDirty,
            orderMap = nextLayerOrder,
        )
    } else if (savedWearable != null) {
        VisualParams.projectWearableSlot(params, slot, savedWearable)
    } else {
        params
    }
    val clearHistory = slot == WearableType.SHAPE
    val clearCompare = clearHistory || remainingDirty.isEmpty()
    val nextSlotRevisions = if (slot.allowsMultipleLayers && oldKey != targetKey) {
        slotRevisions.bumpAllRevisions(listOf(oldKey, targetKey))
    } else {
        slotRevisions.bumpRevision(slot, targetKey.second)
    }
    return copy(
        baselineParams = nextBaseline,
        params = nextParams,
        dirty = remainingDirty.isNotEmpty(),
        dirtySlots = remainingDirty,
        syncPending = if (slot == WearableType.SHAPE) false else syncPending,
        syncSaveAsNewPending = if (slot == WearableType.SHAPE) false else syncSaveAsNewPending,
        shapeSyncRetryRequest = if (slot == WearableType.SHAPE) null else shapeSyncRetryRequest,
        undoStack = if (clearHistory) emptyList() else undoStack,
        redoStack = if (clearHistory) emptyList() else redoStack,
        dragStartSnapshot = if (clearHistory) null else dragStartSnapshot,
        comparingBaseline = if (clearCompare) false else comparingBaseline,
        morphBlend = if (clearHistory) BodyShapeMorphBlendState() else morphBlend,
        wearableLoadStates = nextLoadStates,
        savedWearables = nextSaved,
        draftWearables = nextDrafts,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
        slotRevisions = nextSlotRevisions,
    )
}

internal fun BodyShapeEditorState.onWearableDiscardedImpl(slot: WearableType, itemId: UUID? = null): BodyShapeEditorState {
    val key = slot to itemId
    val saved = if (!slot.allowsMultipleLayers) {
        savedWearables[key] ?: savedWearables.entries.firstOrNull { it.key.first == slot }?.value
    } else {
        savedWearables[key]
    }
    val remainingDirty = dirtySlots.removeSlotKey(slot, key)
    val nextDrafts = if (saved != null) {
        draftWearables.putCanonical(slot, key, saved)
    } else {
        draftWearables.removeSlotKey(slot, key)
    }
    val baseParams = padVisualParams(baselineParams ?: VisualParams.defaultParams())
    val restoredParams = if (slot.allowsMultipleLayers) {
        projectStackableParams(
            slot = slot,
            slotBaseParams = baseParams,
            draftMap = nextDrafts,
            dirtyKeys = remainingDirty,
        )
    } else {
        if (saved != null) {
            VisualParams.projectWearableSlot(params, slot, saved)
        } else {
            copySlotParamBytes(from = baseParams, into = padVisualParams(params), slot = slot)
        }
    }
    val clearHistory = slot == WearableType.SHAPE
    val clearCompare = clearHistory || remainingDirty.isEmpty()
    return copy(
        params = restoredParams,
        dirty = remainingDirty.isNotEmpty(),
        dirtySlots = remainingDirty,
        draftWearables = nextDrafts,
        shapeSyncRetryRequest = if (slot == WearableType.SHAPE) null else shapeSyncRetryRequest,
        undoStack = if (clearHistory) emptyList() else undoStack,
        redoStack = if (clearHistory) emptyList() else redoStack,
        dragStartSnapshot = if (clearHistory) null else dragStartSnapshot,
        comparingBaseline = if (clearCompare) false else comparingBaseline,
        morphBlend = if (clearHistory) BodyShapeMorphBlendState() else morphBlend,
        slotRevisions = slotRevisions.bumpRevision(slot, itemId),
    )
}

internal fun BodyShapeEditorState.restoreSlotSnapshotImpl(
    slot: WearableType,
    previousWearable: LLWearable?,
    previousParams: ByteArray,
    wasSlotDirty: Boolean,
    itemId: UUID? = null,
    expectedSlotRevision: Long? = null,
    previousUndoStack: List<ShapeHistorySnapshot>? = null,
    previousRedoStack: List<ShapeHistorySnapshot>? = null,
): BodyShapeEditorState {
    val key = activeKeyFor(slot, itemId)
    if (expectedSlotRevision != null && slotRevisionFor(slot, key.second) != expectedSlotRevision) {
        return this
    }
    val nextDirtySlots = if (wasSlotDirty) dirtySlots.addCanonical(slot, key) else dirtySlots.removeSlotKey(slot, key)
    val nextDraftWearables = if (previousWearable != null) {
        draftWearables.putCanonical(slot, key, previousWearable)
    } else {
        draftWearables.removeSlotKey(slot, key)
    }
    val nextParams = if (slot.allowsMultipleLayers &&
        hasParameterizedWearableForSlot(slot, savedWearables, nextDraftWearables)
    ) {
        val preferredKey = activeLayerIds[slot]?.let { slot to it } ?: key
        projectStackableParams(
            slot = slot,
            slotBaseParams = previousParams,
            draftMap = nextDraftWearables,
            dirtyKeys = nextDirtySlots,
            preferredActiveKey = preferredKey,
        )
    } else {
        copySlotParamBytes(
            from = padVisualParams(previousParams),
            into = padVisualParams(params),
            slot = slot,
        )
    }
    val restored = copy(
        params = nextParams,
        dirty = nextDirtySlots.isNotEmpty(),
        dirtySlots = nextDirtySlots,
        draftWearables = nextDraftWearables,
        comparingBaseline = false,
        slotRevisions = slotRevisions.bumpRevision(slot, key.second),
    )
    if (slot != WearableType.SHAPE) {
        return restored
    }
    val restoredSnapshot = restored.currentHistorySnapshot()
    val nextUndoStack = if (previousUndoStack != null) {
        previousUndoStack
    } else if (undoStack.lastOrNull() == restoredSnapshot) {
        undoStack.dropLast(1)
    } else {
        undoStack
    }
    val nextRedoStack = previousRedoStack ?: redoStack
    return restored.copy(
        undoStack = nextUndoStack,
        redoStack = nextRedoStack,
        dragStartSnapshot = null,
    )
}

internal fun BodyShapeEditorState.projectStackableParams(
    slot: WearableType,
    currentParams: ByteArray = params,
    slotBaseParams: ByteArray? = baselineParams,
    savedMap: Map<Pair<WearableType, UUID?>, LLWearable> = savedWearables,
    draftMap: Map<Pair<WearableType, UUID?>, LLWearable> = draftWearables,
    dirtyKeys: Set<Pair<WearableType, UUID?>> = dirtySlots,
    orderMap: Map<WearableType, List<UUID?>> = wornLayerOrder,
    preferredActiveKey: Pair<WearableType, UUID?>? = null,
): ByteArray {
    val keys = orderedLayerKeysFor(slot, savedMap, draftMap, orderMap)
    val layers = buildList {
        for (key in keys) {
            if (key in dirtyKeys) continue
            val wearable = draftMap[key] ?: savedMap[key] ?: continue
            add(wearable)
        }
        for (key in keys) {
            if (key !in dirtyKeys) continue
            val wearable = draftMap[key] ?: savedMap[key] ?: continue
            add(wearable)
        }
        if (preferredActiveKey != null && preferredActiveKey.first == slot) {
            val activeWearable = draftMap[preferredActiveKey] ?: savedMap[preferredActiveKey]
            if (activeWearable != null) {
                add(activeWearable)
            }
        }
    }
    if (layers.isEmpty()) {
        var out = padVisualParams(currentParams)
        if (slotBaseParams != null) {
            out = copySlotParamBytes(from = padVisualParams(slotBaseParams), into = out, slot = slot)
        }
        return out
    }
    return VisualParams.projectWearableSlot(
        base = padVisualParams(currentParams),
        wearableType = slot,
        layers = layers,
    )
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Apply a continuous slider drag update. Captures [dragStartSnapshot] on the first drag tick
 * and clears [redoStack] / [comparingBaseline]; call [onSliderDragFinished] on pointer release
 * to coalesce the entire drag into a single undo step.
 */
internal fun BodyShapeEditorState.onSliderChangedImpl(
    spec: ShapeSliderSpec,
    normalized: Float,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val slot = spec.wearableType
    val resolvedItemId = if (slot.allowsMultipleLayers && itemId == null) activeLayerIds[slot] else itemId
    val key = activeKeyFor(slot, resolvedItemId)
    val existingWearable = activeWearableFor(slot, key.second)
    val nextDraftWearables = existingWearable?.let { wearable ->
        draftWearables.putCanonical(slot, key, wearable.withSliderNormalized(spec, normalized))
    } ?: draftWearables
    val migratedSaved = if (!slot.allowsMultipleLayers && key.second != null && key !in savedWearables) {
        savedWearables[slot to null]?.let { savedWearables.putCanonical(slot, key, it) } ?: savedWearables
    } else {
        savedWearables
    }
    val migratedLoadStates = if (!slot.allowsMultipleLayers && key.second != null && key !in wearableLoadStates) {
        wearableLoadStates[slot to null]?.let { wearableLoadStates.putCanonical(slot, key, it) } ?: wearableLoadStates
    } else {
        wearableLoadStates
    }
    val isShape = slot == WearableType.SHAPE
    val dragAnchor = if (isShape) dragStartSnapshot ?: currentHistorySnapshot() else dragStartSnapshot
    val nextDirtySlots = dirtySlots.addCanonical(slot, key)
    val nextActiveLayerIds = if (slot.allowsMultipleLayers) activeLayerIds + (slot to key.second) else activeLayerIds
    val nextLayerOrder = if (slot.allowsMultipleLayers) {
        withLayerOrder(wornLayerOrder, slot, key.second)
    } else {
        wornLayerOrder
    }
    val next = if (slot.allowsMultipleLayers && existingWearable != null) {
        projectStackableParams(
            slot = slot,
            savedMap = migratedSaved,
            draftMap = nextDraftWearables,
            dirtyKeys = nextDirtySlots,
            orderMap = nextLayerOrder,
            preferredActiveKey = key,
        )
    } else {
        VisualParams.writeSlider(params, spec, normalized)
    }
    return copy(
        params = next,
        dirty = true,
        dirtySlots = nextDirtySlots,
        wearableLoadStates = migratedLoadStates,
        savedWearables = migratedSaved,
        draftWearables = nextDraftWearables,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
        redoStack = if (isShape) emptyList() else redoStack,
        dragStartSnapshot = dragAnchor,
        comparingBaseline = false,
        morphBlend = if (isShape && morphBlend.active) BodyShapeMorphBlendState() else morphBlend,
        slotRevisions = slotRevisions.bumpRevision(slot, key.second),
    )
}

/**
 * Commit the in-progress drag captured by [onSliderChanged] as a single bounded undo step.
 */
internal fun BodyShapeEditorState.onSliderDragFinishedImpl(): BodyShapeEditorState {
    val anchor = dragStartSnapshot ?: return this
    val currentShapeDraft = draftWearables.entries.firstOrNull { it.key.first == WearableType.SHAPE }?.value
    val changed = !slotBytesEqual(anchor.shapeParams, params, WearableType.SHAPE) ||
        anchor.shapeDraft != currentShapeDraft
    return copy(
        undoStack = if (changed) pushHistory(undoStack, anchor) else undoStack,
        dragStartSnapshot = null,
    )
}

/**
 * Apply a discrete slider edit (such as inline numeric entry) and immediately record one
 * bounded undo step, clearing [redoStack] and exiting [comparingBaseline].
 */
internal fun BodyShapeEditorState.onSliderCommittedImpl(
    spec: ShapeSliderSpec,
    normalized: Float,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val slot = spec.wearableType
    val isShape = slot == WearableType.SHAPE
    val settled = if (isShape) onSliderDragFinished() else this
    val resolvedItemId = if (slot.allowsMultipleLayers && itemId == null) settled.activeLayerIds[slot] else itemId
    val key = settled.activeKeyFor(slot, resolvedItemId)
    val existingWearable = settled.activeWearableFor(slot, key.second)
    val nextDraftWearables = existingWearable?.let { wearable ->
        settled.draftWearables.putCanonical(slot, key, wearable.withSliderNormalized(spec, normalized))
    } ?: settled.draftWearables
    val migratedSaved = if (!slot.allowsMultipleLayers && key.second != null && key !in settled.savedWearables) {
        settled.savedWearables[slot to null]?.let { settled.savedWearables.putCanonical(slot, key, it) } ?: settled.savedWearables
    } else {
        settled.savedWearables
    }
    val nextDirtySlots = settled.dirtySlots.addCanonical(slot, key)
    val nextLayerOrder = if (slot.allowsMultipleLayers) {
        withLayerOrder(settled.wornLayerOrder, slot, key.second)
    } else {
        settled.wornLayerOrder
    }
    val next = if (slot.allowsMultipleLayers && existingWearable != null) {
        settled.projectStackableParams(
            slot = slot,
            savedMap = migratedSaved,
            draftMap = nextDraftWearables,
            dirtyKeys = nextDirtySlots,
            orderMap = nextLayerOrder,
            preferredActiveKey = key,
        )
    } else {
        VisualParams.writeSlider(settled.params, spec, normalized)
    }
    if (next.contentEquals(settled.params) && nextDraftWearables == settled.draftWearables) {
        return settled.copy(comparingBaseline = false)
    }
    val migratedLoadStates = if (!slot.allowsMultipleLayers && key.second != null && key !in settled.wearableLoadStates) {
        settled.wearableLoadStates[slot to null]?.let { settled.wearableLoadStates.putCanonical(slot, key, it) } ?: settled.wearableLoadStates
    } else {
        settled.wearableLoadStates
    }
    val nextActiveLayerIds = if (slot.allowsMultipleLayers) settled.activeLayerIds + (slot to key.second) else settled.activeLayerIds
    val nextUndo = if (isShape) pushHistory(settled.undoStack, settled.currentHistorySnapshot()) else settled.undoStack
    return settled.copy(
        params = next,
        dirty = true,
        dirtySlots = nextDirtySlots,
        wearableLoadStates = migratedLoadStates,
        savedWearables = migratedSaved,
        draftWearables = nextDraftWearables,
        activeLayerIds = nextActiveLayerIds,
        wornLayerOrder = nextLayerOrder,
        undoStack = nextUndo,
        redoStack = if (isShape) emptyList() else settled.redoStack,
        dragStartSnapshot = if (isShape) null else settled.dragStartSnapshot,
        comparingBaseline = false,
        morphBlend = if (isShape && settled.morphBlend.active) BodyShapeMorphBlendState() else settled.morphBlend,
        slotRevisions = settled.slotRevisions.bumpRevision(slot, key.second),
    )
}

/**
 * Restore a single slider parameter to its [baselineParams] value and record one undo step.
 */
internal fun BodyShapeEditorState.onResetSliderToBaselineImpl(
    spec: ShapeSliderSpec,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val isShape = spec.wearableType == WearableType.SHAPE
    val settled = if (isShape) onSliderDragFinished() else this
    val slot = spec.wearableType
    val resolvedItemId = if (slot.allowsMultipleLayers && itemId == null) settled.activeLayerIds[slot] else itemId
    val key = settled.activeKeyFor(slot, resolvedItemId)
    val base = settled.baselineParams ?: return settled
    val idx = spec.paramIndex
    if (idx !in settled.params.indices || idx !in base.indices) return settled

    if (slot.allowsMultipleLayers) {
        val saved = settled.savedWearables[key]
        val active = settled.draftWearables[key] ?: saved
        if (saved != null && active != null) {
            val baseNormalized = saved.readSliderNormalizedOrNull(spec) ?: VisualParams.readSlider(base, spec)
            val activeNormalized = active.readSliderNormalizedOrNull(spec) ?: VisualParams.readSlider(settled.params, spec)
            val baseByte = (baseNormalized * 255f).roundToInt().coerceIn(0, 255)
            val activeByte = (activeNormalized * 255f).roundToInt().coerceIn(0, 255)
            val savedParamFloat = saved.parameters[spec.wearableParamId]
            if (activeByte == baseByte && active.parameters[spec.wearableParamId] == savedParamFloat) {
                return settled.copy(comparingBaseline = false)
            }
            val nextWearable = if (savedParamFloat != null) {
                active.withParameter(spec.wearableParamId, savedParamFloat)
            } else {
                active.copy(parameters = active.parameters - spec.wearableParamId)
            }
            val nextDraftWearables = settled.draftWearables.putCanonical(slot, key, nextWearable)
            val nextLayerOrder = withLayerOrder(settled.wornLayerOrder, slot, key.second)
            val nextDirtySlots = if (nextWearable != saved) {
                settled.dirtySlots.addCanonical(slot, key)
            } else {
                settled.dirtySlots.removeSlotKey(slot, key)
            }
            val nextParams = settled.projectStackableParams(
                slot = slot,
                slotBaseParams = base,
                draftMap = nextDraftWearables,
                dirtyKeys = nextDirtySlots,
                orderMap = nextLayerOrder,
                preferredActiveKey = key,
            )
            return settled.copy(
                params = nextParams,
                dirty = nextDirtySlots.isNotEmpty(),
                dirtySlots = nextDirtySlots,
                draftWearables = nextDraftWearables,
                activeLayerIds = settled.activeLayerIds + (slot to key.second),
                wornLayerOrder = nextLayerOrder,
                comparingBaseline = false,
                slotRevisions = settled.slotRevisions.bumpRevision(slot, key.second),
            )
        }
    }

    if (settled.params[idx] == base[idx]) return settled.copy(comparingBaseline = false)

    val nextUndo = if (isShape) pushHistory(settled.undoStack, settled.currentHistorySnapshot()) else settled.undoStack
    val nextParams = settled.params.copyOf().also { it[idx] = base[idx] }
    val baseNormalized = VisualParams.readSlider(base, spec)
    val saved = settled.savedWearables[key]
        ?: if (!slot.allowsMultipleLayers) {
            settled.savedWearables.entries.firstOrNull { it.key.first == slot }?.value
        } else {
            null
        }
    val nextWearable = settled.activeWearableFor(slot, key.second)?.let { wearable ->
        when {
            saved == null -> wearable.withSliderNormalized(spec, baseNormalized)

            spec.wearableParamId in saved.parameters -> wearable.withParameter(
                spec.wearableParamId,
                saved.parameters.getValue(spec.wearableParamId),
            )

            else -> wearable.copy(parameters = wearable.parameters - spec.wearableParamId)
        }
    }
    val nextDraftWearables = nextWearable?.let { wearable ->
        settled.draftWearables.putCanonical(slot, key, wearable)
    } ?: settled.draftWearables
    val slotStillDirty = !slotBytesEqual(nextParams, base, slot) ||
        (saved != null && nextWearable != null && nextWearable != saved)
    val nextDirtySlots = if (slotStillDirty) {
        settled.dirtySlots.addCanonical(slot, key)
    } else {
        settled.dirtySlots.removeSlotKey(slot, key)
    }
    return settled.copy(
        params = nextParams,
        dirty = nextDirtySlots.isNotEmpty(),
        dirtySlots = nextDirtySlots,
        draftWearables = nextDraftWearables,
        undoStack = nextUndo,
        redoStack = if (isShape) emptyList() else settled.redoStack,
        dragStartSnapshot = if (isShape) null else settled.dragStartSnapshot,
        comparingBaseline = false,
        slotRevisions = settled.slotRevisions.bumpRevision(slot, key.second),
    )
}

/**
 * Atomically apply a map of imported [WearableType.SHAPE] `avatar_lad.xml` parameter IDs and
 * float weights onto [params] and the active `SHAPE` draft wearable, pushing a single
 * [ShapeHistorySnapshot] onto [undoStack] and marking [WearableType.SHAPE] dirty.
 */
internal fun BodyShapeEditorState.onImportShapeParamsImpl(
    importedParams: Map<Int, Float>,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val settled = onSliderDragFinished()
    if (!settled.hydrated || importedParams.isEmpty()) return settled
    val slot = WearableType.SHAPE
    val key = settled.activeKeyFor(slot, itemId)
    var nextParams = padVisualParams(settled.params)
    var nextWearable = settled.activeWearableFor(slot, key.second)
    var appliedAny = false
    for ((paramId, rawFloat) in importedParams) {
        if (!rawFloat.isFinite()) continue
        val spec = VisualParams.sliderFor(slot, paramId) ?: continue
        val clamped = rawFloat.coerceIn(spec.valueMin, spec.valueMax)
        val normalized = VisualParams.wearableFloatToNormalized(spec, clamped)
        nextParams = VisualParams.writeSlider(nextParams, spec, normalized)
        nextWearable = nextWearable?.withParameter(spec.wearableParamId, clamped)
        appliedAny = true
    }
    if (!appliedAny) return settled
    val nextDraftWearables = nextWearable?.let { wearable ->
        settled.draftWearables.putCanonical(slot, key, wearable)
    } ?: settled.draftWearables
    if (nextParams.contentEquals(settled.params) && nextDraftWearables == settled.draftWearables) {
        return settled.copy(comparingBaseline = false)
    }
    val migratedSaved = if (key.second != null && key !in settled.savedWearables) {
        settled.savedWearables[slot to null]?.let { settled.savedWearables.putCanonical(slot, key, it) } ?: settled.savedWearables
    } else {
        settled.savedWearables
    }
    val migratedLoadStates = if (key.second != null && key !in settled.wearableLoadStates) {
        settled.wearableLoadStates[slot to null]?.let { settled.wearableLoadStates.putCanonical(slot, key, it) } ?: settled.wearableLoadStates
    } else {
        settled.wearableLoadStates
    }
    val nextUndo = pushHistory(settled.undoStack, settled.currentHistorySnapshot())
    return settled.copy(
        params = nextParams,
        dirty = true,
        dirtySlots = settled.dirtySlots.addCanonical(slot, key),
        wearableLoadStates = migratedLoadStates,
        savedWearables = migratedSaved,
        draftWearables = nextDraftWearables,
        undoStack = nextUndo,
        redoStack = emptyList(),
        dragStartSnapshot = null,
        comparingBaseline = false,
        morphBlend = BodyShapeMorphBlendState(),
        slotRevisions = settled.slotRevisions.bumpRevision(WearableType.SHAPE),
    )
}

/** Atomically commit pre-blended `WearableType.SHAPE` bytes as one undoable step and close morph mode. */
internal fun BodyShapeEditorState.commitBlendedShapeBytesImpl(
    blendedShapeParams: ByteArray,
    itemId: UUID? = null,
): BodyShapeEditorState {
    val settled = onSliderDragFinished()
    if (!settled.hydrated) return settled
    val slot = WearableType.SHAPE
    val key = settled.activeKeyFor(slot, itemId)
    val nextParams = copySlotParamBytes(from = padVisualParams(blendedShapeParams), into = padVisualParams(settled.params), slot = slot)
    val nextWearable = projectBlendedShapeWearable(settled.activeWearableFor(slot, key.second), nextParams)
    val nextDraftWearables = nextWearable?.let { settled.draftWearables.putCanonical(slot, key, it) } ?: settled.draftWearables
    if (nextParams.contentEquals(settled.params) && nextDraftWearables == settled.draftWearables) {
        return settled.copy(comparingBaseline = false, morphBlend = BodyShapeMorphBlendState())
    }
    val migratedSaved = if (key.second != null && key !in settled.savedWearables) {
        settled.savedWearables[slot to null]?.let { settled.savedWearables.putCanonical(slot, key, it) } ?: settled.savedWearables
    } else {
        settled.savedWearables
    }
    val migratedLoadStates = if (key.second != null && key !in settled.wearableLoadStates) {
        settled.wearableLoadStates[slot to null]?.let { settled.wearableLoadStates.putCanonical(slot, key, it) } ?: settled.wearableLoadStates
    } else {
        settled.wearableLoadStates
    }
    return settled.copy(
        params = nextParams,
        dirty = true,
        dirtySlots = settled.dirtySlots.addCanonical(slot, key),
        wearableLoadStates = migratedLoadStates,
        savedWearables = migratedSaved,
        draftWearables = nextDraftWearables,
        undoStack = pushHistory(settled.undoStack, settled.currentHistorySnapshot()),
        redoStack = emptyList(),
        dragStartSnapshot = null,
        comparingBaseline = false,
        morphBlend = BodyShapeMorphBlendState(),
        slotRevisions = settled.slotRevisions.bumpRevision(WearableType.SHAPE),
    )
}

/** Revert the most recent history step and push the current state onto [redoStack]. */
internal fun BodyShapeEditorState.onUndoImpl(): BodyShapeEditorState {
    if (!hydrated) return this
    val current = currentHistorySnapshot()
    if (dragStartSnapshot != null && dragStartSnapshot != current) {
        return applyHistorySnapshot(
            target = dragStartSnapshot,
            nextUndoStack = undoStack,
            nextRedoStack = pushHistory(redoStack, current),
        )
    }
    var remainingUndo = undoStack
    while (remainingUndo.isNotEmpty() && remainingUndo.last() == current) {
        remainingUndo = remainingUndo.dropLast(1)
    }
    if (remainingUndo.isEmpty()) {
        return if (dragStartSnapshot != null || remainingUndo.size != undoStack.size) {
            copy(undoStack = remainingUndo, dragStartSnapshot = null)
        } else {
            this
        }
    }
    val target = remainingUndo.last()
    val nextUndo = remainingUndo.dropLast(1)
    return applyHistorySnapshot(
        target = target,
        nextUndoStack = nextUndo,
        nextRedoStack = pushHistory(redoStack, current),
    )
}

/** Re-apply the most recently undone history step and push the current state onto [undoStack]. */
internal fun BodyShapeEditorState.onRedoImpl(): BodyShapeEditorState {
    if (!hydrated || redoStack.isEmpty()) return this
    val target = redoStack.last()
    val current = currentHistorySnapshot()
    return applyHistorySnapshot(
        target = target,
        nextUndoStack = pushHistory(undoStack, current),
        nextRedoStack = redoStack.dropLast(1),
    )
}

/**
 * Toggle transient baseline comparison mode without modifying [params], [dirtySlots], or history.
 */
internal fun BodyShapeEditorState.onToggleCompareBaselineImpl(): BodyShapeEditorState {
    if (!hydrated || baselineParams == null) return this
    val nextComparing = !comparingBaseline
    if (nextComparing && slotBytesEqual(params, baselineParams, WearableType.SHAPE)) return this
    return copy(comparingBaseline = nextComparing)
}

internal fun BodyShapeEditorState.setComparingBaselineImpl(comparing: Boolean): BodyShapeEditorState {
    if (!comparing) return copy(comparingBaseline = false)
    if (!hydrated || baselineParams == null || slotBytesEqual(params, baselineParams, WearableType.SHAPE)) return this
    return copy(comparingBaseline = true)
}

internal fun BodyShapeEditorState.snapshotImpl(): BodyShapeEditorState = copy(
    baselineParams = baselineParams?.copyOf(),
    params = params.copyOf(),
)

internal fun BodyShapeEditorState.onRevertImpl(): BodyShapeEditorState {
    val settled = onSliderDragFinished()
    val base = padVisualParams(settled.baselineParams ?: VisualParams.defaultParams())
    val remainingDirty = settled.dirtySlots.filterNot { it.first == WearableType.SHAPE }.toSet()
    val restored = if (remainingDirty.isEmpty()) {
        base
    } else {
        copySlotParamBytes(from = base, into = padVisualParams(settled.params), slot = WearableType.SHAPE)
    }
    val shapeKey = settled.activeKeyFor(WearableType.SHAPE)
    val savedShape = settled.savedWearables[shapeKey]
        ?: settled.savedWearables.entries.firstOrNull { it.key.first == WearableType.SHAPE }?.value
    val nextDraftWearables = if (savedShape != null) {
        settled.draftWearables.putCanonical(WearableType.SHAPE, shapeKey, savedShape)
    } else {
        settled.draftWearables.filterKeys { it.first != WearableType.SHAPE }
    }
    val changed = !restored.contentEquals(settled.params) || nextDraftWearables != settled.draftWearables
    val nextUndo = if (changed) pushHistory(settled.undoStack, settled.currentHistorySnapshot()) else settled.undoStack
    val nextSlotRevisions = if (changed || remainingDirty != settled.dirtySlots) {
        settled.slotRevisions.bumpRevision(WearableType.SHAPE)
    } else {
        settled.slotRevisions
    }
    return settled.copy(
        params = restored,
        dirty = remainingDirty.isNotEmpty(),
        dirtySlots = remainingDirty,
        draftWearables = nextDraftWearables,
        syncPending = false,
        syncSaveAsNewPending = false,
        shapeSyncRetryRequest = null,
        undoStack = nextUndo,
        redoStack = if (changed) emptyList() else settled.redoStack,
        dragStartSnapshot = null,
        comparingBaseline = false,
        morphBlend = BodyShapeMorphBlendState(),
        slotRevisions = nextSlotRevisions,
    )
}

internal fun BodyShapeEditorState.onDiscardAllImpl(): BodyShapeEditorState {
    val restored = (baselineParams ?: VisualParams.defaultParams()).copyOf()
    val keysToBump = buildSet {
        add(WearableType.SHAPE to null)
        addAll(dirtySlots)
        addAll(draftWearables.keys)
        addAll(savedWearables.keys)
        addAll(slotRevisions.keys)
    }
    return copy(
        params = restored,
        dirty = false,
        dirtySlots = emptySet(),
        draftWearables = savedWearables.toMap(),
        syncPending = false,
        syncSaveAsNewPending = false,
        shapeSyncRetryRequest = null,
        undoStack = emptyList(),
        redoStack = emptyList(),
        dragStartSnapshot = null,
        comparingBaseline = false,
        morphBlend = BodyShapeMorphBlendState(),
        slotRevisions = slotRevisions.bumpAllRevisions(keysToBump),
    )
}

internal fun BodyShapeEditorState.onResetNeutralImpl(itemId: UUID? = null): BodyShapeEditorState {
    val settled = onSliderDragFinished()
    val neutralAll = VisualParams.defaultParams()
    val otherDirty = settled.dirtySlots.filterNot { it.first == WearableType.SHAPE }.toSet()
    val currentParams = padVisualParams(settled.params)
    val nextParams = copySlotParamBytes(
        from = neutralAll,
        into = currentParams,
        slot = WearableType.SHAPE,
    )
    if (VisualParams.IDX_MALE in currentParams.indices && VisualParams.IDX_MALE in nextParams.indices) {
        nextParams[VisualParams.IDX_MALE] = currentParams[VisualParams.IDX_MALE]
    }
    val shapeKey = settled.activeKeyFor(WearableType.SHAPE, itemId)
    val shapeDiffersFromBaseline = settled.baselineParams != null && !slotBytesEqual(nextParams, settled.baselineParams, WearableType.SHAPE)
    val nextDirtySlots = if (shapeDiffersFromBaseline) otherDirty + shapeKey else otherDirty
    val nextDraftWearables = settled.activeWearableFor(WearableType.SHAPE, shapeKey.second)?.let { baseWearable ->
        var updated = baseWearable
        for (spec in VisualParams.EDITABLE_SLIDERS) {
            if (spec.paramIndex == VisualParams.IDX_MALE) continue
            updated = updated.withSliderNormalized(spec, spec.defaultNormalized)
        }
        settled.draftWearables.putCanonical(WearableType.SHAPE, shapeKey, updated)
    } ?: settled.draftWearables
    val changed = !nextParams.contentEquals(settled.params) || nextDraftWearables != settled.draftWearables
    val nextUndo = if (changed) pushHistory(settled.undoStack, settled.currentHistorySnapshot()) else settled.undoStack
    val nextSlotRevisions = if (changed || nextDirtySlots != settled.dirtySlots) {
        settled.slotRevisions.bumpRevision(WearableType.SHAPE)
    } else {
        settled.slotRevisions
    }
    return settled.copy(
        params = nextParams,
        dirty = nextDirtySlots.isNotEmpty(),
        dirtySlots = nextDirtySlots,
        draftWearables = nextDraftWearables,
        undoStack = nextUndo,
        redoStack = if (changed) emptyList() else settled.redoStack,
        dragStartSnapshot = null,
        comparingBaseline = false,
        morphBlend = BodyShapeMorphBlendState(),
        slotRevisions = nextSlotRevisions,
    )
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Shared pure state machine for all three shape/appearance editors
 * (`BodyShapeStudioContent`, `BodyShapeSlidersTab`, and `AppearanceEditorTab`).
 *
 * Prevents clobbering the resident's real shape when the editor opens before `AvatarAppearance`
 * arrives, preserves unsaved edits once the user drags a slider, retains a pre-edit baseline
 * snapshot so Revert restores the resident's actual shape rather than neutral defaults, and
 * tracks explicit wearable loading states per `(WearableType, UUID?)` layer so failed fetches
 * never fall back to `LLWearable.createDefault` and multi-layer drafts remain isolated.
 */
data class BodyShapeEditorState(
    val hydrated: Boolean = false,
    val dirty: Boolean = false,
    val baselineParams: ByteArray? = null,
    val params: ByteArray = VisualParams.defaultParams(),
    val lastAppearanceRevision: Long = -1L,
    val wearableLoadStates: Map<Pair<WearableType, UUID?>, WearableLoadState> = emptyMap(),
    val savedWearables: Map<Pair<WearableType, UUID?>, LLWearable> = emptyMap(),
    val draftWearables: Map<Pair<WearableType, UUID?>, LLWearable> = emptyMap(),
    val dirtySlots: Set<Pair<WearableType, UUID?>> = emptySet(),
    val activeLayerIds: Map<WearableType, UUID?> = emptyMap(),
    val wornLayerOrder: Map<WearableType, List<UUID?>> = emptyMap(),
    val syncPending: Boolean = false,
    val syncSaveAsNewPending: Boolean = false,
    val shapeSyncRetryRequest: ShapeSyncRetryRequest? = null,
    val undoStack: List<ShapeHistorySnapshot> = emptyList(),
    val redoStack: List<ShapeHistorySnapshot> = emptyList(),
    val dragStartSnapshot: ShapeHistorySnapshot? = null,
    val comparingBaseline: Boolean = false,
    val morphBlend: BodyShapeMorphBlendState = BodyShapeMorphBlendState(),
    val wearableInvalidationRevision: Long = 0L,
    val slotRevisions: Map<Pair<WearableType, UUID?>, Long> = emptyMap(),
) {
    val canRevert: Boolean
        get() = hydrated &&
            baselineParams != null &&
            (!slotBytesEqual(params, baselineParams, WearableType.SHAPE) || hasDirtyLayerInSlot(WearableType.SHAPE))

    val canUndo: Boolean
        get() = hydrated && (undoStack.isNotEmpty() || dragStartSnapshot != null)

    val canRedo: Boolean
        get() = hydrated && redoStack.isNotEmpty()

    val canCompare: Boolean
        get() = hydrated &&
            baselineParams != null &&
            (comparingBaseline || !slotBytesEqual(params, baselineParams, WearableType.SHAPE))

    /**
     * VisualParams to render in the live 3D scene (overlays [WearableType.SHAPE] bytes from
     * [baselineParams] onto [params] while [comparingBaseline] is active so unsaved non-shape
     * previews stay intact).
     */
    val previewParams: ByteArray
        get() = when {
            comparingBaseline && baselineParams != null -> copySlotParamBytes(
                from = padVisualParams(baselineParams),
                into = padVisualParams(params),
                slot = WearableType.SHAPE,
            )

            morphBlend.active && morphBlend.canScrubOrApply(isMale) && morphBlend.targetParams != null -> blendShapeParams(
                sourceParams = params,
                targetParams = morphBlend.targetParams,
                blendFactor = morphBlend.blendFactor,
                lockedCategories = morphBlend.lockedCategories,
            )

            else -> params
        }

    /** True when the current [params] represent a male avatar (`IDX_MALE`, id=80 >= 0.5). */
    val isMale: Boolean
        get() = VisualParams.isMaleAvatar(params)

    /** True when any wearable slot or shape slider has unsaved edits. */
    val hasAnyDirty: Boolean
        get() = dirty || dirtySlots.isNotEmpty()

    fun isSliderModifiedFromBaseline(
        spec: ShapeSliderSpec,
        itemId: UUID? = null,
    ): Boolean {
        val slot = spec.wearableType
        if (slot.allowsMultipleLayers) {
            val resolvedItemId = itemId ?: activeLayerIds[slot]
            val key = slot to resolvedItemId
            val saved = savedWearables[key]
            val active = draftWearables[key] ?: saved
            if (saved != null && active != null) {
                val baseNormalized = saved.readSliderNormalizedOrNull(spec)
                    ?: baselineParams?.let { VisualParams.readSlider(it, spec) }
                    ?: spec.defaultNormalized
                val activeNormalized = active.readSliderNormalizedOrNull(spec)
                    ?: VisualParams.readSlider(params, spec)
                val baseByte = (baseNormalized * 255f).roundToInt().coerceIn(0, 255)
                val activeByte = (activeNormalized * 255f).roundToInt().coerceIn(0, 255)
                return activeByte != baseByte
            }
        }
        val base = baselineParams ?: return false
        if (!hydrated) return false
        val idx = spec.paramIndex
        if (idx !in params.indices || idx !in base.indices) return false
        return params[idx] != base[idx]
    }

    private fun currentHistorySnapshot(): ShapeHistorySnapshot {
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

    private fun applyHistorySnapshot(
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

    fun slotRevisionFor(slot: WearableType, itemId: UUID? = null): Long = slotRevisions[revisionKeyFor(slot, itemId)] ?: 0L

    private fun bumpRevisionsForReplacedParams(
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

    private fun pushHistory(
        stack: List<ShapeHistorySnapshot>,
        snapshot: ShapeHistorySnapshot,
    ): List<ShapeHistorySnapshot> {
        val next = stack + snapshot
        return if (next.size > MAX_HISTORY_STEPS) next.takeLast(MAX_HISTORY_STEPS) else next
    }

    fun loadStateFor(slot: WearableType, itemId: UUID? = null): WearableLoadState? {
        wearableLoadStates[slot to itemId]?.let { return it }
        if (slot.allowsMultipleLayers) return null
        return if (itemId != null) {
            wearableLoadStates[slot to null]
        } else {
            wearableLoadStates.entries.firstOrNull { it.key.first == slot }?.value
        }
    }

    fun activeWearableFor(slot: WearableType, itemId: UUID? = null): LLWearable? {
        (draftWearables[slot to itemId] ?: savedWearables[slot to itemId])?.let { return it }
        if (slot.allowsMultipleLayers) return null
        return if (itemId != null) {
            draftWearables[slot to null] ?: savedWearables[slot to null]
        } else {
            draftWearables.entries.firstOrNull { it.key.first == slot }?.value
                ?: savedWearables.entries.firstOrNull { it.key.first == slot }?.value
        }
    }

    fun isSlotDirty(slot: WearableType, itemId: UUID? = null): Boolean {
        if ((slot to itemId) in dirtySlots) return true
        if (slot.allowsMultipleLayers) return false
        return if (itemId != null) {
            (slot to null) in dirtySlots
        } else {
            dirtySlots.any { it.first == slot }
        }
    }

    fun hasDirtyLayerInSlot(slot: WearableType): Boolean = dirtySlots.any { it.first == slot }

    private data class EvictedWearableCaches(
        val wearableLoadStates: Map<Pair<WearableType, UUID?>, WearableLoadState>,
        val savedWearables: Map<Pair<WearableType, UUID?>, LLWearable>,
        val draftWearables: Map<Pair<WearableType, UUID?>, LLWearable>,
        val wearableInvalidationRevision: Long,
    )

    private fun evictStaleCleanWearables(
        incoming: ByteArray,
        activeDirtySlots: Set<WearableType>,
    ): EvictedWearableCaches {
        if (savedWearables.isEmpty() && draftWearables.isEmpty() && wearableLoadStates.isEmpty()) {
            return EvictedWearableCaches(
                wearableLoadStates = wearableLoadStates,
                savedWearables = savedWearables,
                draftWearables = draftWearables,
                wearableInvalidationRevision = wearableInvalidationRevision,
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
        return EvictedWearableCaches(
            wearableLoadStates = nextWearableLoadStates,
            savedWearables = nextSavedWearables,
            draftWearables = nextDraftWearables,
            wearableInvalidationRevision = if (evictedAny) wearableInvalidationRevision + 1L else wearableInvalidationRevision,
        )
    }

    fun onAppearanceUpdate(appearance: AvatarAppearanceState?): BodyShapeEditorState {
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
                wearableInvalidationRevision = evicted.wearableInvalidationRevision,
                slotRevisions = nextSlotRevisions,
            )
        }
        if (appearance.revision == lastAppearanceRevision) {
            return this
        }
        val incoming = padVisualParams(appearance.visualParams)
        if (!hasAnyDirty) {
            val evicted = evictStaleCleanWearables(incoming = incoming, activeDirtySlots = emptySet())
            val nextSlotRevisions = bumpRevisionsForReplacedParams(previousParams = params, nextParams = incoming)
            return copy(
                baselineParams = incoming,
                params = incoming.copyOf(),
                lastAppearanceRevision = appearance.revision,
                wearableLoadStates = evicted.wearableLoadStates,
                savedWearables = evicted.savedWearables,
                draftWearables = evicted.draftWearables,
                comparingBaseline = false,
                wearableInvalidationRevision = evicted.wearableInvalidationRevision,
                slotRevisions = nextSlotRevisions,
            )
        }
        val activeDirtySlots: Set<WearableType> = buildSet {
            for ((slot, _) in dirtySlots) add(slot)
            if (dirty && isEmpty()) add(WearableType.SHAPE)
        }
        val evicted = evictStaleCleanWearables(incoming = incoming, activeDirtySlots = activeDirtySlots)
        val currentBaseline = baselineParams?.let(::padVisualParams)
        val currentParams = padVisualParams(params)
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
            wearableInvalidationRevision = evicted.wearableInvalidationRevision,
            slotRevisions = nextSlotRevisions,
        )
    }

    fun onSlotsInvalidated(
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

    private fun activeKeyFor(slot: WearableType, itemId: UUID? = null): Pair<WearableType, UUID?> {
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

    private fun <V> Map<Pair<WearableType, UUID?>, V>.putCanonical(
        slot: WearableType,
        key: Pair<WearableType, UUID?>,
        value: V,
    ): Map<Pair<WearableType, UUID?>, V> = if (!slot.allowsMultipleLayers) {
        filterKeys { it.first != slot } + (key to value)
    } else {
        this + (key to value)
    }

    private fun <V> Map<Pair<WearableType, UUID?>, V>.removeSlotKey(
        slot: WearableType,
        key: Pair<WearableType, UUID?>,
    ): Map<Pair<WearableType, UUID?>, V> = if (!slot.allowsMultipleLayers) {
        filterKeys { it.first != slot }
    } else {
        this - key
    }

    private fun Set<Pair<WearableType, UUID?>>.addCanonical(
        slot: WearableType,
        key: Pair<WearableType, UUID?>,
    ): Set<Pair<WearableType, UUID?>> = if (!slot.allowsMultipleLayers) {
        filterNot { it.first == slot }.toSet() + key
    } else {
        this + key
    }

    private fun Set<Pair<WearableType, UUID?>>.removeSlotKey(
        slot: WearableType,
        key: Pair<WearableType, UUID?>,
    ): Set<Pair<WearableType, UUID?>> = if (!slot.allowsMultipleLayers) {
        filterNot { it.first == slot }.toSet()
    } else {
        this - key
    }

    /**
     * Apply a continuous slider drag update. Captures [dragStartSnapshot] on the first drag tick
     * and clears [redoStack] / [comparingBaseline]; call [onSliderDragFinished] on pointer release
     * to coalesce the entire drag into a single undo step.
     */
    fun onSliderChanged(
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
    fun onSliderDragFinished(): BodyShapeEditorState {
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
    fun onSliderCommitted(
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
    fun onResetSliderToBaseline(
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
    fun onImportShapeParams(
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
    internal fun commitBlendedShapeBytes(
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
    fun onUndo(): BodyShapeEditorState {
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
    fun onRedo(): BodyShapeEditorState {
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
    fun onToggleCompareBaseline(): BodyShapeEditorState {
        if (!hydrated || baselineParams == null) return this
        val nextComparing = !comparingBaseline
        if (nextComparing && slotBytesEqual(params, baselineParams, WearableType.SHAPE)) return this
        return copy(comparingBaseline = nextComparing)
    }

    fun setComparingBaseline(comparing: Boolean): BodyShapeEditorState {
        if (!comparing) return copy(comparingBaseline = false)
        if (!hydrated || baselineParams == null || slotBytesEqual(params, baselineParams, WearableType.SHAPE)) return this
        return copy(comparingBaseline = true)
    }

    fun snapshot(): BodyShapeEditorState = copy(
        baselineParams = baselineParams?.copyOf(),
        params = params.copyOf(),
    )

    fun onRevert(): BodyShapeEditorState {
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

    fun onDiscardAll(): BodyShapeEditorState {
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

    fun onResetNeutral(itemId: UUID? = null): BodyShapeEditorState {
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

    fun onSyncedToGrid(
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

    fun onSyncStarted(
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

    fun onSyncFinishedWithError(): BodyShapeEditorState = copy(
        syncPending = false,
        syncSaveAsNewPending = false,
    )

    /**
     * Reconcile grid sync progress from [AppearanceSyncState].
     * Keeps [dirty] active on `Uploading`, `Baking`, or pre-upload `Failed`, and reconciles the
     * saved draft via [onSyncedToGrid] when [AppearanceSyncState.Succeeded] or a post-upload
     * rebake failure (`Failed(persisted = true)`) is observed for an in-flight sync.
     */
    fun onSyncStateChanged(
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

    /**
     * Select the active layer for a stackable [slot] (and optionally update its canonical worn
     * [layerOrder]), immediately re-projecting [params] so cached layer chip switches refresh the
     * live 3D preview without waiting for a slider move or network fetch.
     */
    fun onActiveLayerSelected(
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
    fun onWornLayerOrdersChanged(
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

    fun onWearableLoading(slot: WearableType, itemId: UUID? = null): BodyShapeEditorState {
        val key = slot to itemId
        return copy(
            wearableLoadStates = wearableLoadStates.putCanonical(slot, key, WearableLoadState.Loading),
        )
    }

    fun onWearableLoaded(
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

    fun onWearableLoadFailed(slot: WearableType, reason: String? = null, itemId: UUID? = null): BodyShapeEditorState {
        val key = slot to itemId
        val slotDirty = isSlotDirty(slot, itemId)
        return copy(
            wearableLoadStates = wearableLoadStates.putCanonical(slot, key, WearableLoadState.LoadFailed(reason)),
            savedWearables = savedWearables.removeSlotKey(slot, key),
            draftWearables = if (slotDirty) draftWearables else draftWearables.removeSlotKey(slot, key),
        )
    }

    fun onWearableEdited(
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
    fun onWearableTintChanged(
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
    fun onResetWearableTint(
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

    fun onWearableSaved(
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
            wearableLoadStates = nextLoadStates,
            savedWearables = nextSaved,
            draftWearables = nextDrafts,
            activeLayerIds = nextActiveLayerIds,
            wornLayerOrder = nextLayerOrder,
            slotRevisions = nextSlotRevisions,
        )
    }

    fun onWearableDiscarded(slot: WearableType, itemId: UUID? = null): BodyShapeEditorState {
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
            slotRevisions = slotRevisions.bumpRevision(slot, itemId),
        )
    }

    fun restoreSlotSnapshot(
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

    private fun projectStackableParams(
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

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BodyShapeEditorState) return false
        return hydrated == other.hydrated &&
            dirty == other.dirty &&
            lastAppearanceRevision == other.lastAppearanceRevision &&
            baselineParams.contentEquals(other.baselineParams) &&
            params.contentEquals(other.params) &&
            wearableLoadStates == other.wearableLoadStates &&
            savedWearables == other.savedWearables &&
            draftWearables == other.draftWearables &&
            dirtySlots == other.dirtySlots &&
            activeLayerIds == other.activeLayerIds &&
            wornLayerOrder == other.wornLayerOrder &&
            syncPending == other.syncPending &&
            syncSaveAsNewPending == other.syncSaveAsNewPending &&
            shapeSyncRetryRequest == other.shapeSyncRetryRequest &&
            undoStack == other.undoStack &&
            redoStack == other.redoStack &&
            dragStartSnapshot == other.dragStartSnapshot &&
            comparingBaseline == other.comparingBaseline &&
            morphBlend == other.morphBlend &&
            wearableInvalidationRevision == other.wearableInvalidationRevision &&
            slotRevisions == other.slotRevisions
    }

    override fun hashCode(): Int {
        var result = hydrated.hashCode()
        result = 31 * result + dirty.hashCode()
        result = 31 * result + (baselineParams?.contentHashCode() ?: 0)
        result = 31 * result + params.contentHashCode()
        result = 31 * result + lastAppearanceRevision.hashCode()
        result = 31 * result + wearableLoadStates.hashCode()
        result = 31 * result + savedWearables.hashCode()
        result = 31 * result + draftWearables.hashCode()
        result = 31 * result + dirtySlots.hashCode()
        result = 31 * result + activeLayerIds.hashCode()
        result = 31 * result + wornLayerOrder.hashCode()
        result = 31 * result + syncPending.hashCode()
        result = 31 * result + syncSaveAsNewPending.hashCode()
        result = 31 * result + (shapeSyncRetryRequest?.hashCode() ?: 0)
        result = 31 * result + undoStack.hashCode()
        result = 31 * result + redoStack.hashCode()
        result = 31 * result + (dragStartSnapshot?.hashCode() ?: 0)
        result = 31 * result + comparingBaseline.hashCode()
        result = 31 * result + morphBlend.hashCode()
        result = 31 * result + wearableInvalidationRevision.hashCode()
        result = 31 * result + slotRevisions.hashCode()
        return result
    }

    companion object {
        const val MAX_HISTORY_STEPS: Int = 50

        fun initial(appearance: AvatarAppearanceState?): BodyShapeEditorState = BodyShapeEditorState().onAppearanceUpdate(appearance)

        fun paramIndicesFor(slot: WearableType): Set<Int> = VisualParams.wireIndicesFor(slot)
    }
}

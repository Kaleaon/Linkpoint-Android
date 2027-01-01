package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Shared appearance draft controller owned by [app.linkpoint.viewer.ViewerHost] and keyed by
 * `selfId`.
 *
 * Preserves unsaved edits and pre-edit baselines across navigation between `AppearanceEditorTab`,
 * `OutfitsAndWornTab`, and Live 3D Preview (`BodyShapeStudioSheet`), and synchronizes
 * [app.linkpoint.core.ViewerSession.setDirtyAppearanceSlots] (or the legacy
 * [app.linkpoint.core.ViewerSession.setAppearanceEditingDirty] callback) whenever the active
 * dirty wearable slot set changes or diverges from session state.
 */
class AppearanceDraftController(
    private val setSessionEditingDirty: (Boolean) -> Unit = {},
    private val setSessionDirtySlots: ((Set<WearableType>) -> Unit)? = null,
    private val getSessionDirtySlots: (() -> Set<WearableType>)? = null,
    private val setSessionDirtyLayers: ((Set<Pair<WearableType, UUID?>>) -> Unit)? = null,
    private val getSessionDirtyLayers: (() -> Set<Pair<WearableType, UUID?>>)? = null,
    private val avatarAppearanceProvider: (UUID?) -> AvatarAppearanceState? = { null },
) {
    private val lock = Any()
    private var activeSelfId: UUID? = null
    private var lastReportedDirtySlots: Set<WearableType> = emptySet()
    private var lastReportedDirtyLayers: Set<Pair<WearableType, UUID?>> = emptySet()

    private val _state = MutableStateFlow(BodyShapeEditorState())
    val state: StateFlow<BodyShapeEditorState> = _state.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    /**
     * Bind the controller to [selfId]. If [selfId] differs from the previously active avatar ID,
     * resets the draft state, clears undo/redo history, re-hydrates from [appearance], and clears
     * the session dirty flag if it was previously active.
     */
    fun bindSelfId(
        selfId: UUID?,
        appearance: AvatarAppearanceState? = avatarAppearanceProvider(selfId),
    ) {
        synchronized(lock) {
            if (selfId != activeSelfId) {
                activeSelfId = selfId
                val _ = commitLocked(BodyShapeEditorState.initial(appearance))
                return
            }
            val current = _state.value
            if (!current.hydrated && appearance != null) {
                val _ = commitLocked(current.onAppearanceUpdate(appearance))
            }
        }
    }

    /**
     * Reset all draft edits and cached wearable load states (on disconnect, new session, or full
     * outfit replacement), optionally re-hydrating from [appearance].
     */
    fun reset(
        selfId: UUID? = activeSelfId,
        appearance: AvatarAppearanceState? = avatarAppearanceProvider(selfId),
    ) {
        synchronized(lock) {
            activeSelfId = selfId
            val _ = commitLocked(BodyShapeEditorState.initial(appearance))
        }
    }

    /**
     * Invalidate cached load states, drafts, and dirty entries for [slots] (scoped to [itemIds]
     * when non-empty for stackable slots) while preserving unsaved edits and undo history in
     * unrelated slots.
     */
    fun invalidateSlots(
        slots: Set<WearableType>,
        selfId: UUID? = activeSelfId,
        appearance: AvatarAppearanceState? = avatarAppearanceProvider(selfId),
        itemIds: Set<UUID> = emptySet(),
    ) {
        if (slots.isEmpty()) return
        synchronized(lock) {
            if (selfId != activeSelfId) {
                activeSelfId = selfId
                val _ = commitLocked(BodyShapeEditorState.initial(appearance))
                return
            }
            val _ = commitLocked(
                _state.value.onSlotsInvalidated(
                    slots = slots,
                    appearance = appearance,
                    itemIds = itemIds,
                ),
            )
        }
    }

    fun onAppearanceUpdate(
        selfId: UUID?,
        appearance: AvatarAppearanceState?,
    ) {
        synchronized(lock) {
            if (selfId != activeSelfId) {
                activeSelfId = selfId
                val _ = commitLocked(BodyShapeEditorState.initial(appearance))
                return
            }
            val _ = commitLocked(_state.value.onAppearanceUpdate(appearance))
        }
    }

    fun onSliderChanged(
        spec: ShapeSliderSpec,
        normalized: Float,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onSliderChanged(spec, normalized, itemId) }

    fun onSliderDragFinished() {
        updateLocked { it.onSliderDragFinished() }
    }

    /** Records a single undoable history step when a slider drag or stepper tap completes. */
    fun commitSliderEdit() {
        onSliderDragFinished()
    }

    fun onSliderCommitted(
        spec: ShapeSliderSpec,
        normalized: Float,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onSliderCommitted(spec, normalized, itemId) }

    fun onResetSliderToBaseline(
        spec: ShapeSliderSpec,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onResetSliderToBaseline(spec, itemId) }

    fun onImportShapeParams(
        importedParams: Map<Int, Float>,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onImportShapeParams(importedParams, itemId) }

    /** Apply a proportional body shape preset atomically as a single undoable step. */
    fun onApplyShapePreset(
        presetParams: Map<Int, Float>,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onImportShapeParams(presetParams, itemId) }

    fun onOpenMorphBlend(): BodyShapeEditorState = updateAndReturnLocked { it.onOpenMorphBlend() }

    fun onCancelMorphBlend(): BodyShapeEditorState = updateAndReturnLocked { it.onCancelMorphBlend() }

    fun onMorphTargetLoading(
        itemId: UUID?,
        assetId: UUID,
        name: String,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onMorphTargetLoading(itemId, assetId, name) }

    fun onMorphTargetLoaded(
        itemId: UUID?,
        assetId: UUID,
        name: String,
        wearable: LLWearable,
        targetParams: ByteArray,
        initialBlendFactor: Float = 0.35f,
    ): BodyShapeEditorState = updateAndReturnLocked {
        it.onMorphTargetLoaded(itemId, assetId, name, wearable, targetParams, initialBlendFactor)
    }

    fun onMorphTargetLoadFailed(
        itemId: UUID?,
        assetId: UUID,
        name: String,
        errorMessage: String,
    ): BodyShapeEditorState = updateAndReturnLocked {
        it.onMorphTargetLoadFailed(itemId, assetId, name, errorMessage)
    }

    fun onMorphBlendFactorChanged(blendFactor: Float): BodyShapeEditorState = updateAndReturnLocked {
        it.onMorphBlendFactorChanged(blendFactor)
    }

    fun onToggleMorphCategoryLock(category: String): BodyShapeEditorState = updateAndReturnLocked {
        it.onToggleMorphCategoryLock(category)
    }

    fun onToggleMorphLockGroup(group: ShapeMorphLockGroup): BodyShapeEditorState = updateAndReturnLocked {
        it.onToggleMorphLockGroup(group)
    }

    fun onConfirmMorphSexMismatch(): BodyShapeEditorState = updateAndReturnLocked {
        it.onConfirmMorphSexMismatch()
    }

    fun onApplyMorphBlend(itemId: UUID? = null): BodyShapeEditorState = updateAndReturnLocked {
        it.onApplyMorphBlend(itemId)
    }

    fun onUndo(): BodyShapeEditorState = updateAndReturnLocked { it.onUndo() }

    fun onRedo(): BodyShapeEditorState = updateAndReturnLocked { it.onRedo() }

    fun undo(): BodyShapeEditorState? = synchronized(lock) {
        val current = _state.value
        if (!current.canUndo) return@synchronized null
        commitLocked(current.onUndo())
    }

    fun redo(): BodyShapeEditorState? = synchronized(lock) {
        val current = _state.value
        if (!current.canRedo) return@synchronized null
        commitLocked(current.onRedo())
    }

    fun onToggleCompareBaseline(): BodyShapeEditorState = updateAndReturnLocked { it.onToggleCompareBaseline() }

    fun onRevert(): BodyShapeEditorState = updateAndReturnLocked { it.onRevert() }

    fun onDiscardAll(): BodyShapeEditorState = updateAndReturnLocked { it.onDiscardAll() }

    fun onResetNeutral(itemId: UUID? = null): BodyShapeEditorState = updateAndReturnLocked { it.onResetNeutral(itemId) }

    fun onSyncStarted(
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ) {
        updateLocked { it.onSyncStarted(saveAsNew = saveAsNew, newShapeName = newShapeName) }
    }

    fun onSyncFinishedWithError() {
        updateLocked { it.onSyncFinishedWithError() }
    }

    fun onSyncStateChanged(
        syncState: AppearanceSyncState,
        shapeItemId: UUID? = null,
        shapeName: String? = null,
        ownerId: UUID? = null,
        savedAsNew: Boolean = false,
    ) {
        updateLocked {
            it.onSyncStateChanged(
                syncState = syncState,
                shapeItemId = shapeItemId,
                shapeName = shapeName,
                ownerId = ownerId,
                savedAsNew = savedAsNew,
            )
        }
    }

    fun onActiveLayerSelected(
        slot: WearableType,
        itemId: UUID?,
        layerOrder: List<UUID?>? = null,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onActiveLayerSelected(slot, itemId, layerOrder) }

    fun onWornLayerOrdersChanged(
        updatedOrders: Map<WearableType, List<UUID?>>,
    ): BodyShapeEditorState = updateAndReturnLocked { it.onWornLayerOrdersChanged(updatedOrders) }

    fun onWearableLoading(slot: WearableType, itemId: UUID? = null) {
        updateLocked { it.onWearableLoading(slot, itemId) }
    }

    fun onWearableLoaded(
        slot: WearableType,
        wearable: LLWearable,
        itemId: UUID? = null,
        layerOrder: List<UUID?>? = null,
    ) {
        updateLocked { it.onWearableLoaded(slot, wearable, itemId, layerOrder) }
    }

    fun onWearableLoadFailed(slot: WearableType, reason: String? = null, itemId: UUID? = null) {
        updateLocked { it.onWearableLoadFailed(slot, reason, itemId) }
    }

    fun onWearableEdited(
        slot: WearableType,
        nextWearable: LLWearable?,
        nextParams: ByteArray,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked {
        it.onWearableEdited(slot, nextWearable, nextParams, itemId)
    }

    fun onWearableTintChanged(
        slot: WearableType,
        red: Float,
        green: Float,
        blue: Float,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked {
        it.onWearableTintChanged(slot, red, green, blue, itemId)
    }

    fun onResetWearableTint(
        slot: WearableType,
        itemId: UUID? = null,
    ): BodyShapeEditorState = updateAndReturnLocked {
        it.onResetWearableTint(slot, itemId)
    }

    fun onWearableSaved(
        slot: WearableType,
        savedWearable: LLWearable?,
        itemId: UUID? = null,
        newItemId: UUID? = itemId,
    ) {
        updateLocked { state ->
            val saved = state.onWearableSaved(slot, savedWearable, itemId, newItemId)
            if (slot == WearableType.SHAPE) {
                saved.copy(
                    undoStack = emptyList(),
                    redoStack = emptyList(),
                    dragStartSnapshot = null,
                    comparingBaseline = false,
                )
            } else {
                saved
            }
        }
    }

    fun onWearableDiscarded(slot: WearableType, itemId: UUID? = null): BodyShapeEditorState = updateAndReturnLocked { it.onWearableDiscarded(slot, itemId) }

    fun restoreSlotSnapshot(
        slot: WearableType,
        previousWearable: LLWearable?,
        previousParams: ByteArray,
        wasSlotDirty: Boolean,
        itemId: UUID? = null,
        expectedSlotRevision: Long? = null,
        previousUndoStack: List<ShapeHistorySnapshot>? = null,
        previousRedoStack: List<ShapeHistorySnapshot>? = null,
    ): BodyShapeEditorState = updateAndReturnLocked {
        it.restoreSlotSnapshot(
            slot = slot,
            previousWearable = previousWearable,
            previousParams = previousParams,
            wasSlotDirty = wasSlotDirty,
            itemId = itemId,
            expectedSlotRevision = expectedSlotRevision,
            previousUndoStack = previousUndoStack,
            previousRedoStack = previousRedoStack,
        )
    }

    private inline fun updateLocked(transform: (BodyShapeEditorState) -> BodyShapeEditorState) {
        synchronized(lock) {
            val _ = commitLocked(transform(_state.value))
        }
    }

    private inline fun updateAndReturnLocked(
        transform: (BodyShapeEditorState) -> BodyShapeEditorState,
    ): BodyShapeEditorState = synchronized(lock) {
        commitLocked(transform(_state.value))
    }

    private fun commitLocked(next: BodyShapeEditorState): BodyShapeEditorState {
        _state.value = next
        _canUndo.value = next.canUndo
        _canRedo.value = next.canRedo
        val nextDirtyLayers: Set<Pair<WearableType, UUID?>> = buildSet {
            addAll(next.dirtySlots)
            if (next.dirty && isEmpty()) add(WearableType.SHAPE to null)
        }
        val nextDirtySlots: Set<WearableType> = nextDirtyLayers.mapTo(LinkedHashSet()) { it.first }
        val layerSink = setSessionDirtyLayers
        val slotSink = setSessionDirtySlots
        if (layerSink != null) {
            val sessionDiverged = getSessionDirtyLayers?.invoke()?.let { it != nextDirtyLayers } ?: false
            if (nextDirtyLayers != lastReportedDirtyLayers || sessionDiverged) {
                lastReportedDirtyLayers = nextDirtyLayers
                lastReportedDirtySlots = nextDirtySlots
                layerSink(nextDirtyLayers)
            }
        } else if (slotSink != null) {
            val sessionDiverged = getSessionDirtySlots?.invoke()?.let { it != nextDirtySlots } ?: false
            if (nextDirtySlots != lastReportedDirtySlots || sessionDiverged) {
                lastReportedDirtyLayers = nextDirtyLayers
                lastReportedDirtySlots = nextDirtySlots
                slotSink(nextDirtySlots)
            }
        } else {
            val prevDirty = lastReportedDirtySlots.isNotEmpty()
            val nextDirty = nextDirtySlots.isNotEmpty()
            lastReportedDirtyLayers = nextDirtyLayers
            lastReportedDirtySlots = nextDirtySlots
            if (nextDirty != prevDirty) {
                setSessionEditingDirty(nextDirty)
            }
        }
        return next
    }
}

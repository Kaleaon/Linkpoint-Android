package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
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

    fun slotRevisionFor(slot: WearableType, itemId: UUID? = null): Long = slotRevisions[revisionKeyFor(slot, itemId)] ?: 0L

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
    fun onAppearanceUpdate(appearance: AvatarAppearanceState?): BodyShapeEditorState = onAppearanceUpdateImpl(appearance)

    fun onSlotsInvalidated(
        slots: Set<WearableType>,
        appearance: AvatarAppearanceState? = null,
        itemIds: Set<UUID> = emptySet(),
    ): BodyShapeEditorState = onSlotsInvalidatedImpl(
        slots = slots,
        appearance = appearance,
        itemIds = itemIds,
    )

    fun onSliderChanged(
        spec: ShapeSliderSpec,
        normalized: Float,
        itemId: UUID? = null,
    ): BodyShapeEditorState = onSliderChangedImpl(
        spec = spec,
        normalized = normalized,
        itemId = itemId,
    )

    fun onSliderDragFinished(): BodyShapeEditorState = onSliderDragFinishedImpl()

    fun onSliderCommitted(
        spec: ShapeSliderSpec,
        normalized: Float,
        itemId: UUID? = null,
    ): BodyShapeEditorState = onSliderCommittedImpl(
        spec = spec,
        normalized = normalized,
        itemId = itemId,
    )

    fun onResetSliderToBaseline(
        spec: ShapeSliderSpec,
        itemId: UUID? = null,
    ): BodyShapeEditorState = onResetSliderToBaselineImpl(
        spec = spec,
        itemId = itemId,
    )

    fun onImportShapeParams(
        importedParams: Map<Int, Float>,
        itemId: UUID? = null,
    ): BodyShapeEditorState = onImportShapeParamsImpl(
        importedParams = importedParams,
        itemId = itemId,
    )

    internal fun commitBlendedShapeBytes(
        blendedShapeParams: ByteArray,
        itemId: UUID? = null,
    ): BodyShapeEditorState = commitBlendedShapeBytesImpl(
        blendedShapeParams = blendedShapeParams,
        itemId = itemId,
    )

    fun onUndo(): BodyShapeEditorState = onUndoImpl()

    fun onRedo(): BodyShapeEditorState = onRedoImpl()

    fun onToggleCompareBaseline(): BodyShapeEditorState = onToggleCompareBaselineImpl()

    fun setComparingBaseline(comparing: Boolean): BodyShapeEditorState = setComparingBaselineImpl(comparing)

    fun snapshot(): BodyShapeEditorState = snapshotImpl()

    fun onRevert(): BodyShapeEditorState = onRevertImpl()

    fun onDiscardAll(): BodyShapeEditorState = onDiscardAllImpl()

    fun onResetNeutral(itemId: UUID? = null): BodyShapeEditorState = onResetNeutralImpl(itemId)

    fun onSyncedToGrid(
        shapeItemId: UUID? = null,
        shapeName: String? = null,
        ownerId: UUID? = null,
        savedAsNew: Boolean = false,
    ): BodyShapeEditorState = onSyncedToGridImpl(
        shapeItemId = shapeItemId,
        shapeName = shapeName,
        ownerId = ownerId,
        savedAsNew = savedAsNew,
    )

    fun onSyncStarted(
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ): BodyShapeEditorState = onSyncStartedImpl(
        saveAsNew = saveAsNew,
        newShapeName = newShapeName,
    )

    fun onSyncFinishedWithError(): BodyShapeEditorState = onSyncFinishedWithErrorImpl()

    fun onSyncStateChanged(
        syncState: AppearanceSyncState,
        shapeItemId: UUID? = null,
        shapeName: String? = null,
        ownerId: UUID? = null,
        savedAsNew: Boolean = false,
    ): BodyShapeEditorState = onSyncStateChangedImpl(
        syncState = syncState,
        shapeItemId = shapeItemId,
        shapeName = shapeName,
        ownerId = ownerId,
        savedAsNew = savedAsNew,
    )

    fun onActiveLayerSelected(
        slot: WearableType,
        itemId: UUID?,
        layerOrder: List<UUID?>? = null,
    ): BodyShapeEditorState = onActiveLayerSelectedImpl(
        slot = slot,
        itemId = itemId,
        layerOrder = layerOrder,
    )

    fun onWornLayerOrdersChanged(
        updatedOrders: Map<WearableType, List<UUID?>>,
    ): BodyShapeEditorState = onWornLayerOrdersChangedImpl(updatedOrders)

    fun onWearableLoading(slot: WearableType, itemId: UUID? = null): BodyShapeEditorState = onWearableLoadingImpl(slot, itemId)

    fun onWearableLoaded(
        slot: WearableType,
        wearable: LLWearable,
        itemId: UUID? = null,
        layerOrder: List<UUID?>? = null,
    ): BodyShapeEditorState = onWearableLoadedImpl(
        slot = slot,
        wearable = wearable,
        itemId = itemId,
        layerOrder = layerOrder,
    )

    fun onWearableLoadFailed(slot: WearableType, reason: String? = null, itemId: UUID? = null): BodyShapeEditorState = onWearableLoadFailedImpl(slot, reason, itemId)

    fun onWearableEdited(
        slot: WearableType,
        nextWearable: LLWearable?,
        nextParams: ByteArray,
        itemId: UUID? = null,
    ): BodyShapeEditorState = onWearableEditedImpl(
        slot = slot,
        nextWearable = nextWearable,
        nextParams = nextParams,
        itemId = itemId,
    )

    fun onWearableTintChanged(
        slot: WearableType,
        red: Float,
        green: Float,
        blue: Float,
        itemId: UUID? = null,
    ): BodyShapeEditorState = onWearableTintChangedImpl(
        slot = slot,
        red = red,
        green = green,
        blue = blue,
        itemId = itemId,
    )

    fun onResetWearableTint(
        slot: WearableType,
        itemId: UUID? = null,
    ): BodyShapeEditorState = onResetWearableTintImpl(
        slot = slot,
        itemId = itemId,
    )

    fun onWearableSaved(
        slot: WearableType,
        savedWearable: LLWearable?,
        itemId: UUID? = null,
        newItemId: UUID? = itemId,
    ): BodyShapeEditorState = onWearableSavedImpl(
        slot = slot,
        savedWearable = savedWearable,
        itemId = itemId,
        newItemId = newItemId,
    )

    fun onWearableDiscarded(slot: WearableType, itemId: UUID? = null): BodyShapeEditorState = onWearableDiscardedImpl(slot, itemId)

    fun restoreSlotSnapshot(
        slot: WearableType,
        previousWearable: LLWearable?,
        previousParams: ByteArray,
        wasSlotDirty: Boolean,
        itemId: UUID? = null,
        expectedSlotRevision: Long? = null,
        previousUndoStack: List<ShapeHistorySnapshot>? = null,
        previousRedoStack: List<ShapeHistorySnapshot>? = null,
    ): BodyShapeEditorState = restoreSlotSnapshotImpl(
        slot = slot,
        previousWearable = previousWearable,
        previousParams = previousParams,
        wasSlotDirty = wasSlotDirty,
        itemId = itemId,
        expectedSlotRevision = expectedSlotRevision,
        previousUndoStack = previousUndoStack,
        previousRedoStack = previousRedoStack,
    )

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

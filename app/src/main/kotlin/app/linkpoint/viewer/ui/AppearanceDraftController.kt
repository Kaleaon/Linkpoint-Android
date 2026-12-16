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
internal class AppearanceDraftController(
    private val setSessionEditingDirty: (Boolean) -> Unit = {},
    private val setSessionDirtySlots: ((Set<WearableType>) -> Unit)? = null,
    private val getSessionDirtySlots: (() -> Set<WearableType>)? = null,
    private val avatarAppearanceProvider: (UUID?) -> AvatarAppearanceState? = { null },
) {
    private val lock = Any()
    private var activeSelfId: UUID? = null
    private var lastReportedDirtySlots: Set<WearableType> = emptySet()
    private val history = BodyShapeEditHistory()

    private val _state = MutableStateFlow(BodyShapeEditorState())
    val state: StateFlow<BodyShapeEditorState> = _state.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private fun syncHistoryFlagsLocked() {
        _canUndo.value = history.canUndo
        _canRedo.value = history.canRedo
    }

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
                history.clear()
                syncHistoryFlagsLocked()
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
     * Reset all draft edits and cached wearable load states (on disconnect, new session, outfit
     * switch, or equipping a wearable), optionally re-hydrating from [appearance].
     */
    fun reset(
        selfId: UUID? = activeSelfId,
        appearance: AvatarAppearanceState? = avatarAppearanceProvider(selfId),
    ) {
        synchronized(lock) {
            activeSelfId = selfId
            history.clear()
            syncHistoryFlagsLocked()
            val _ = commitLocked(BodyShapeEditorState.initial(appearance))
        }
    }

    fun onAppearanceUpdate(
        selfId: UUID?,
        appearance: AvatarAppearanceState?,
    ) {
        synchronized(lock) {
            if (selfId != activeSelfId) {
                activeSelfId = selfId
                history.clear()
                syncHistoryFlagsLocked()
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
    ): BodyShapeEditorState = synchronized(lock) {
        history.beginSliderEdit(_state.value)
        commitLocked(_state.value.onSliderChanged(spec, normalized, itemId))
    }

    /** Records a single undoable history step when a slider drag or stepper tap completes. */
    fun commitSliderEdit() {
        synchronized(lock) {
            history.commitSliderEdit(_state.value)
            syncHistoryFlagsLocked()
        }
    }

    fun onRevert(): BodyShapeEditorState = synchronized(lock) {
        val before = _state.value.snapshot()
        val after = commitLocked(_state.value.onRevert())
        history.recordDiscreteEdit(before, after)
        syncHistoryFlagsLocked()
        after
    }

    fun onDiscardAll(): BodyShapeEditorState = synchronized(lock) {
        history.clear()
        syncHistoryFlagsLocked()
        commitLocked(_state.value.onDiscardAll())
    }

    fun onResetNeutral(itemId: UUID? = null): BodyShapeEditorState = synchronized(lock) {
        val before = _state.value.snapshot()
        val after = commitLocked(_state.value.onResetNeutral(itemId))
        history.recordDiscreteEdit(before, after)
        syncHistoryFlagsLocked()
        after
    }

    fun undo(): BodyShapeEditorState? = synchronized(lock) {
        val restored = history.undo() ?: return@synchronized null
        syncHistoryFlagsLocked()
        commitLocked(restored)
    }

    fun redo(): BodyShapeEditorState? = synchronized(lock) {
        val restored = history.redo() ?: return@synchronized null
        syncHistoryFlagsLocked()
        commitLocked(restored)
    }

    fun onSyncStarted() {
        updateLocked { it.onSyncStarted() }
    }

    fun onSyncFinishedWithError() {
        updateLocked { it.copy(syncPending = false) }
    }

    fun onSyncStateChanged(
        syncState: AppearanceSyncState,
        shapeItemId: UUID? = null,
    ) {
        synchronized(lock) {
            val wasPending = _state.value.syncPending
            val _ = commitLocked(_state.value.onSyncStateChanged(syncState, shapeItemId))
            if (wasPending && syncState is AppearanceSyncState.Succeeded) {
                history.clear()
                syncHistoryFlagsLocked()
            }
        }
    }

    fun onWearableLoading(slot: WearableType, itemId: UUID? = null) {
        updateLocked { it.onWearableLoading(slot, itemId) }
    }

    fun onWearableLoaded(slot: WearableType, wearable: LLWearable, itemId: UUID? = null) {
        updateLocked { it.onWearableLoaded(slot, wearable, itemId) }
    }

    fun onWearableLoadFailed(slot: WearableType, reason: String? = null, itemId: UUID? = null) {
        updateLocked { it.onWearableLoadFailed(slot, reason, itemId) }
    }

    fun onWearableEdited(
        slot: WearableType,
        nextWearable: LLWearable?,
        nextParams: ByteArray,
        itemId: UUID? = null,
    ) {
        updateLocked { it.onWearableEdited(slot, nextWearable, nextParams, itemId) }
    }

    fun onWearableSaved(
        slot: WearableType,
        savedWearable: LLWearable?,
        itemId: UUID? = null,
        newItemId: UUID? = itemId,
    ) {
        synchronized(lock) {
            val _ = commitLocked(_state.value.onWearableSaved(slot, savedWearable, itemId, newItemId))
            if (slot == WearableType.SHAPE) {
                history.clear()
                syncHistoryFlagsLocked()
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
    ): BodyShapeEditorState = updateAndReturnLocked {
        it.restoreSlotSnapshot(slot, previousWearable, previousParams, wasSlotDirty, itemId)
    }

    fun restoreStateSnapshot(snapshot: BodyShapeEditorState) {
        updateLocked {
            snapshot.copy(
                baselineParams = snapshot.baselineParams?.copyOf(),
                params = snapshot.params.copyOf(),
            )
        }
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
        val nextDirtySlots: Set<WearableType> = buildSet {
            for ((slot, _) in next.dirtySlots) add(slot)
            if (next.dirty && isEmpty()) add(WearableType.SHAPE)
        }
        val slotSink = setSessionDirtySlots
        if (slotSink != null) {
            val sessionDiverged = getSessionDirtySlots?.invoke()?.let { it != nextDirtySlots } ?: false
            if (nextDirtySlots != lastReportedDirtySlots || sessionDiverged) {
                lastReportedDirtySlots = nextDirtySlots
                slotSink(nextDirtySlots)
            }
        } else {
            val prevDirty = lastReportedDirtySlots.isNotEmpty()
            val nextDirty = nextDirtySlots.isNotEmpty()
            lastReportedDirtySlots = nextDirtySlots
            if (nextDirty != prevDirty) {
                setSessionEditingDirty(nextDirty)
            }
        }
        return next
    }
}

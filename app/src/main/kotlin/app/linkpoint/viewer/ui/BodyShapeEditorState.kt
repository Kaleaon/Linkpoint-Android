package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.ViewerHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Explicit loading lifecycle for a worn wearable fetched from the grid in the Appearance editor. */
internal sealed interface WearableLoadState {
    data object Loading : WearableLoadState
    data class Loaded(val wearable: LLWearable) : WearableLoadState
    data class LoadFailed(val reason: String? = null) : WearableLoadState
}

/**
 * Shared pure state machine for all three shape/appearance editors
 * (`BodyShapeStudioContent`, `BodyShapeSlidersTab`, and `AppearanceEditorTab`).
 *
 * Prevents clobbering the resident's real shape when the editor opens before `AvatarAppearance`
 * arrives, preserves unsaved edits once the user drags a slider, retains a pre-edit baseline
 * snapshot so Revert restores the resident's actual shape rather than neutral defaults, and
 * tracks explicit wearable loading states so failed fetches never fall back to `LLWearable.createDefault`.
 */
internal data class BodyShapeEditorState(
    val hydrated: Boolean = false,
    val dirty: Boolean = false,
    val baselineParams: ByteArray? = null,
    val params: ByteArray = VisualParams.defaultParams(),
    val lastAppearanceRevision: Long = -1L,
    val wearableLoadStates: Map<WearableType, WearableLoadState> = emptyMap(),
    val savedWearables: Map<WearableType, LLWearable> = emptyMap(),
    val draftWearables: Map<WearableType, LLWearable> = emptyMap(),
    val dirtySlots: Set<WearableType> = emptySet(),
    val syncPending: Boolean = false,
) {
    val canRevert: Boolean
        get() = hydrated && baselineParams != null && !params.contentEquals(baselineParams)

    /** True when the current [params] represent a male avatar (`IDX_MALE`, id=80 >= 0.5). */
    val isMale: Boolean
        get() = VisualParams.isMaleAvatar(params)

    /** True when any wearable slot or shape slider has unsaved edits. */
    val hasAnyDirty: Boolean
        get() = dirty || dirtySlots.isNotEmpty()

    fun loadStateFor(slot: WearableType): WearableLoadState? = wearableLoadStates[slot]

    fun activeWearableFor(slot: WearableType): LLWearable? = draftWearables[slot] ?: savedWearables[slot]

    fun isSlotDirty(slot: WearableType): Boolean = slot in dirtySlots

    fun onAppearanceUpdate(appearance: AvatarAppearanceState?): BodyShapeEditorState {
        if (appearance == null || appearance.visualParams.isEmpty()) {
            return this
        }
        if (!hydrated) {
            val incoming = padVisualParams(appearance.visualParams)
            return copy(
                hydrated = true,
                dirty = false,
                baselineParams = incoming,
                params = incoming.copyOf(),
                lastAppearanceRevision = appearance.revision,
            )
        }
        if (!hasAnyDirty && appearance.revision != lastAppearanceRevision) {
            val incoming = padVisualParams(appearance.visualParams)
            return copy(
                baselineParams = incoming,
                params = incoming.copyOf(),
                lastAppearanceRevision = appearance.revision,
            )
        }
        return this
    }

    fun onSliderChanged(spec: ShapeSliderSpec, normalized: Float): BodyShapeEditorState {
        val next = VisualParams.writeSlider(params, spec, normalized)
        return copy(
            params = next,
            dirty = true,
        )
    }

    fun snapshot(): BodyShapeEditorState = copy(
        baselineParams = baselineParams?.copyOf(),
        params = params.copyOf(),
    )

    fun onRevert(): BodyShapeEditorState {
        val restored = (baselineParams ?: VisualParams.defaultParams()).copyOf()
        val remainingDirty = dirtySlots - WearableType.SHAPE
        val savedShape = savedWearables[WearableType.SHAPE]
        return copy(
            params = restored,
            dirty = remainingDirty.isNotEmpty(),
            dirtySlots = remainingDirty,
            draftWearables = if (savedShape != null) {
                draftWearables + (WearableType.SHAPE to savedShape)
            } else {
                draftWearables - WearableType.SHAPE
            },
            syncPending = false,
        )
    }

    fun onDiscardAll(): BodyShapeEditorState {
        val restored = (baselineParams ?: VisualParams.defaultParams()).copyOf()
        return copy(
            params = restored,
            dirty = false,
            dirtySlots = emptySet(),
            draftWearables = savedWearables.toMap(),
            syncPending = false,
        )
    }

    fun onResetNeutral(): BodyShapeEditorState {
        val neutral = VisualParams.defaultParams()
        val isDirty = baselineParams != null && !neutral.contentEquals(baselineParams)
        return copy(
            params = neutral,
            dirty = isDirty,
        )
    }

    fun onSyncedToGrid(): BodyShapeEditorState {
        val remainingDirty = dirtySlots - WearableType.SHAPE
        return copy(
            baselineParams = params.copyOf(),
            dirty = remainingDirty.isNotEmpty(),
            dirtySlots = remainingDirty,
            syncPending = false,
        )
    }

    fun onSyncStarted(): BodyShapeEditorState = copy(syncPending = true)

    /**
     * Reconcile grid sync progress from [AppearanceSyncState].
     * Keeps [dirty] active on `Uploading`, `Baking`, or `Failed`, and clears [dirty] only when
     * [AppearanceSyncState.Succeeded] is observed for an in-flight sync.
     */
    fun onSyncStateChanged(syncState: AppearanceSyncState): BodyShapeEditorState = when (syncState) {
        is AppearanceSyncState.Succeeded -> if (syncPending) onSyncedToGrid() else this
        is AppearanceSyncState.Failed -> if (syncPending) copy(syncPending = false) else this
        is AppearanceSyncState.Uploading, is AppearanceSyncState.Baking, is AppearanceSyncState.Idle -> this
    }

    fun onWearableLoading(slot: WearableType): BodyShapeEditorState = copy(
        wearableLoadStates = wearableLoadStates + (slot to WearableLoadState.Loading),
    )

    fun onWearableLoaded(slot: WearableType, wearable: LLWearable): BodyShapeEditorState {
        val baseParams = baselineParams ?: params
        val synced = wearable.applyToVisualParams(baseParams)
        val nextParams = if (!hasAnyDirty) synced.copyOf() else params
        return copy(
            hydrated = true,
            baselineParams = synced,
            params = nextParams,
            wearableLoadStates = wearableLoadStates + (slot to WearableLoadState.Loaded(wearable)),
            savedWearables = savedWearables + (slot to wearable),
            draftWearables = draftWearables + (slot to wearable),
        )
    }

    fun onWearableLoadFailed(slot: WearableType, reason: String? = null): BodyShapeEditorState = copy(
        wearableLoadStates = wearableLoadStates + (slot to WearableLoadState.LoadFailed(reason)),
        savedWearables = savedWearables - slot,
        draftWearables = if (slot in dirtySlots) draftWearables else draftWearables - slot,
    )

    fun onWearableEdited(
        slot: WearableType,
        nextWearable: LLWearable?,
        nextParams: ByteArray,
    ): BodyShapeEditorState = copy(
        params = nextParams,
        dirty = true,
        dirtySlots = dirtySlots + slot,
        draftWearables = if (nextWearable != null) draftWearables + (slot to nextWearable) else draftWearables,
    )

    fun onWearableSaved(
        slot: WearableType,
        savedWearable: LLWearable?,
    ): BodyShapeEditorState {
        val remainingDirty = dirtySlots - slot
        return copy(
            baselineParams = params.copyOf(),
            dirty = remainingDirty.isNotEmpty(),
            dirtySlots = remainingDirty,
            wearableLoadStates = if (savedWearable != null) {
                wearableLoadStates + (slot to WearableLoadState.Loaded(savedWearable))
            } else {
                wearableLoadStates
            },
            savedWearables = if (savedWearable != null) savedWearables + (slot to savedWearable) else savedWearables,
            draftWearables = if (savedWearable != null) draftWearables + (slot to savedWearable) else draftWearables,
        )
    }

    fun onWearableDiscarded(slot: WearableType): BodyShapeEditorState {
        val saved = savedWearables[slot]
        val baseParams = (baselineParams ?: VisualParams.defaultParams()).copyOf()
        val restoredParams = saved?.applyToVisualParams(baseParams) ?: baseParams
        val remainingDirty = dirtySlots - slot
        return copy(
            params = restoredParams,
            dirty = remainingDirty.isNotEmpty(),
            dirtySlots = remainingDirty,
            draftWearables = if (saved != null) draftWearables + (slot to saved) else draftWearables - slot,
        )
    }

    fun restoreSlotSnapshot(
        slot: WearableType,
        previousWearable: LLWearable?,
        previousParams: ByteArray,
        wasSlotDirty: Boolean,
    ): BodyShapeEditorState {
        val nextDirtySlots = if (wasSlotDirty) dirtySlots + slot else dirtySlots - slot
        return copy(
            params = previousParams.copyOf(),
            dirty = nextDirtySlots.isNotEmpty(),
            dirtySlots = nextDirtySlots,
            draftWearables = if (previousWearable != null) {
                draftWearables + (slot to previousWearable)
            } else {
                draftWearables - slot
            },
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
            syncPending == other.syncPending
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
        result = 31 * result + syncPending.hashCode()
        return result
    }

    companion object {
        fun initial(appearance: AvatarAppearanceState?): BodyShapeEditorState = BodyShapeEditorState().onAppearanceUpdate(appearance)
    }
}

/**
 * Process-scoped draft holder keyed by `selfId` so [AppearanceEditorTab] and [BodyShapeStudioContent]
 * share one live [BodyShapeEditorState] across subview switches and `Live 3D Preview` transitions,
 * while keeping `ViewerSession.setAppearanceEditingDirty` synchronized with `hasAnyDirty`.
 */
internal class HoistedBodyShapeDraftStore(
    private val onDirtyChanged: (Boolean) -> Unit,
) {
    private val lock = Any()
    private var ownerSelfId: UUID? = null
    private val _state = MutableStateFlow(BodyShapeEditorState())
    val state: StateFlow<BodyShapeEditorState> = _state

    fun ensureForAvatar(
        selfId: UUID?,
        appearance: AvatarAppearanceState?,
    ): BodyShapeEditorState = synchronized(lock) {
        val next = when {
            selfId == null -> {
                ownerSelfId = null
                BodyShapeEditorState()
            }

            ownerSelfId != selfId -> {
                ownerSelfId = selfId
                BodyShapeEditorState.initial(appearance)
            }

            else -> _state.value.onAppearanceUpdate(appearance)
        }
        _state.value = next
        onDirtyChanged(next.hasAnyDirty)
        next
    }

    fun update(transform: (BodyShapeEditorState) -> BodyShapeEditorState): BodyShapeEditorState = synchronized(lock) {
        val next = transform(_state.value)
        _state.value = next
        onDirtyChanged(next.hasAnyDirty)
        next
    }

    fun reset() {
        synchronized(lock) {
            ownerSelfId = null
            _state.value = BodyShapeEditorState()
            onDirtyChanged(false)
        }
    }

    fun resetIfOwnerChanged(selfId: UUID?) {
        synchronized(lock) {
            if (ownerSelfId != null && ownerSelfId != selfId) {
                ownerSelfId = selfId
                _state.value = BodyShapeEditorState()
                onDirtyChanged(false)
            }
        }
    }
}

/**
 * Push live shape slider preview params (and Hover `id=11001` preview `hoverHeight`) to [SceneStore]
 * so all three shape editors update the live 3D avatar consistently.
 */
internal fun applyShapePreviewToScene(
    host: ViewerHost,
    selfId: java.util.UUID?,
    nextParams: ByteArray,
    editedSpec: ShapeSliderSpec? = null,
    authoritative: Boolean = false,
) {
    if (selfId == null) return
    val prev = host.session.scene.avatarAppearance(selfId)
    val nextHover = VisualParams.resolvePreviewHoverHeight(
        editedSpec = editedSpec,
        visualParams = nextParams,
        previousHoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
    )
    host.session.scene.applyAvatarAppearance(
        avatarId = selfId,
        textureEntryBytes = ByteArray(0),
        visualParams = nextParams,
        appearanceVersion = prev?.appearanceVersion ?: 1,
        cofVersion = prev?.cofVersion ?: 1,
        hoverHeight = nextHover,
        authoritative = authoritative,
    )
}

/** Pad [raw] VisualParams to [VisualParams.STANDARD_PARAM_COUNT] (249 bytes) with neutral defaults. */
internal fun padVisualParams(raw: ByteArray): ByteArray = if (raw.size >= VisualParams.STANDARD_PARAM_COUNT) {
    raw.copyOf()
} else {
    VisualParams.defaultParams().also { padded ->
        if (raw.isNotEmpty()) {
            raw.copyInto(padded, endIndex = minOf(raw.size, padded.size))
        }
    }
}

/** Filter [sliders] by [query] (matching label or category case-insensitively) and group by category. */
internal fun filterShapeSliders(
    sliders: List<ShapeSliderSpec>,
    query: String,
): Map<String, List<ShapeSliderSpec>> {
    val trimmed = query.trim()
    val matched = if (trimmed.isEmpty()) {
        sliders
    } else {
        sliders.filter { spec ->
            spec.label.contains(trimmed, ignoreCase = true) ||
                spec.category.contains(trimmed, ignoreCase = true)
        }
    }
    return matched.groupBy { it.category }
}

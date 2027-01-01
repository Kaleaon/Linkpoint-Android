package app.linkpoint.viewer.ui

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import java.util.UUID

/** Explicit loading lifecycle for a worn wearable fetched from the grid in the Appearance editor. */
sealed interface WearableLoadState {
    data object Loading : WearableLoadState
    data class Loaded(val wearable: LLWearable) : WearableLoadState
    data class LoadFailed(val reason: String? = null) : WearableLoadState
}

/**
 * Immutable history snapshot of editable [WearableType.SHAPE] state for step-level Undo/Redo.
 */
data class ShapeHistorySnapshot(
    val shapeParams: ByteArray,
    val shapeDraftKey: Pair<WearableType, UUID?>?,
    val shapeDraft: LLWearable?,
    val shapeDirtyKey: Pair<WearableType, UUID?>?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShapeHistorySnapshot) return false
        return shapeParams.contentEquals(other.shapeParams) &&
            shapeDraftKey == other.shapeDraftKey &&
            shapeDraft == other.shapeDraft &&
            shapeDirtyKey == other.shapeDirtyKey
    }

    override fun hashCode(): Int {
        var result = shapeParams.contentHashCode()
        result = 31 * result + (shapeDraftKey?.hashCode() ?: 0)
        result = 31 * result + (shapeDraft?.hashCode() ?: 0)
        result = 31 * result + (shapeDirtyKey?.hashCode() ?: 0)
        return result
    }
}

/**
 * Retains the parameters of an active or pre-persistence failed shape sync so Retry can replay
 * the exact save mode (`saveAsNew` and custom `newShapeName`) across both shape editors.
 */
data class ShapeSyncRetryRequest(
    val saveAsNew: Boolean = false,
    val newShapeName: String? = null,
)

internal fun revisionKeyFor(slot: WearableType, itemId: UUID? = null): Pair<WearableType, UUID?> = if (slot.allowsMultipleLayers) {
    slot to itemId
} else {
    slot to null
}

internal fun Map<Pair<WearableType, UUID?>, Long>.bumpRevision(
    slot: WearableType,
    itemId: UUID? = null,
): Map<Pair<WearableType, UUID?>, Long> {
    val key = revisionKeyFor(slot, itemId)
    return this + (key to ((this[key] ?: 0L) + 1L))
}

internal fun Map<Pair<WearableType, UUID?>, Long>.bumpAllRevisions(
    keys: Iterable<Pair<WearableType, UUID?>>,
): Map<Pair<WearableType, UUID?>, Long> {
    val next = LinkedHashMap(this)
    val seen = HashSet<Pair<WearableType, UUID?>>()
    for ((slot, itemId) in keys) {
        val key = revisionKeyFor(slot, itemId)
        if (seen.add(key)) {
            next[key] = (next[key] ?: 0L) + 1L
        }
    }
    return next
}

internal fun copySlotParamBytes(
    from: ByteArray,
    into: ByteArray,
    slot: WearableType,
): ByteArray {
    val out = into.copyOf()
    for (idx in BodyShapeEditorState.paramIndicesFor(slot)) {
        if (idx in from.indices && idx in out.indices) {
            out[idx] = from[idx]
        }
    }
    return out
}

internal fun slotBytesEqual(
    a: ByteArray,
    b: ByteArray,
    slot: WearableType,
): Boolean {
    for (idx in BodyShapeEditorState.paramIndicesFor(slot)) {
        val av = if (idx in a.indices) a[idx] else 0
        val bv = if (idx in b.indices) b[idx] else 0
        if (av != bv) return false
    }
    return true
}

internal fun withLayerOrder(
    orderMap: Map<WearableType, List<UUID?>>,
    slot: WearableType,
    itemId: UUID?,
    explicitOrder: List<UUID?>? = null,
    replaceItemId: UUID? = null,
): Map<WearableType, List<UUID?>> {
    val baseOrder = explicitOrder ?: orderMap[slot].orEmpty()
    val updated = buildList {
        var replaced = false
        for (existingId in baseOrder) {
            if (replaceItemId != null && existingId == replaceItemId) {
                if (!replaced) {
                    add(itemId)
                    replaced = true
                }
            } else if (existingId !in this) {
                add(existingId)
            }
        }
        if (itemId !in this) {
            add(itemId)
        }
    }
    return orderMap + (slot to updated)
}

internal fun orderedLayerKeysFor(
    slot: WearableType,
    savedMap: Map<Pair<WearableType, UUID?>, LLWearable>,
    draftMap: Map<Pair<WearableType, UUID?>, LLWearable>,
    orderMap: Map<WearableType, List<UUID?>>,
): List<Pair<WearableType, UUID?>> {
    val seen = LinkedHashSet<Pair<WearableType, UUID?>>()
    for (id in orderMap[slot].orEmpty()) {
        val key = slot to id
        if (key in savedMap || key in draftMap) {
            val _ = seen.add(key)
        }
    }
    for (key in savedMap.keys) {
        if (key.first == slot) {
            val _ = seen.add(key)
        }
    }
    for (key in draftMap.keys) {
        if (key.first == slot) {
            val _ = seen.add(key)
        }
    }
    return seen.toList()
}

internal fun projectStackableBaseline(
    slot: WearableType,
    currentBaseline: ByteArray,
    savedMap: Map<Pair<WearableType, UUID?>, LLWearable>,
    orderMap: Map<WearableType, List<UUID?>>,
): ByteArray {
    val keys = orderedLayerKeysFor(slot, savedMap, emptyMap(), orderMap)
    val layers = keys.mapNotNull { savedMap[it] }
    if (layers.isEmpty()) return padVisualParams(currentBaseline)
    return VisualParams.projectWearableSlot(
        base = padVisualParams(currentBaseline),
        wearableType = slot,
        layers = layers,
    )
}

internal fun hasParameterizedWearableForSlot(
    slot: WearableType,
    savedMap: Map<Pair<WearableType, UUID?>, LLWearable>,
    draftMap: Map<Pair<WearableType, UUID?>, LLWearable>,
): Boolean = savedMap.any { (k, w) -> k.first == slot && w.parameters.isNotEmpty() } ||
    draftMap.any { (k, w) -> k.first == slot && w.parameters.isNotEmpty() }

fun applyShapePreviewToSceneStore(
    scene: SceneStore,
    selfId: UUID?,
    nextParams: ByteArray,
    activeGridHoverZ: Float = 0f,
    editedSpec: ShapeSliderSpec? = null,
    authoritative: Boolean = false,
) {
    if (selfId == null) return
    val prev = scene.avatarAppearance(selfId)
    val nextHover = VisualParams.resolvePreviewHoverHeight(
        editedSpec = editedSpec,
        visualParams = nextParams,
        previousHoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
        activeGridHoverZ = activeGridHoverZ,
    )
    scene.applyAvatarAppearance(
        avatarId = selfId,
        textureEntryBytes = ByteArray(0),
        visualParams = nextParams,
        appearanceVersion = prev?.appearanceVersion ?: 0,
        cofVersion = prev?.cofVersion ?: 0,
        hoverHeight = nextHover,
        authoritative = authoritative,
    )
}

/** Pad [raw] VisualParams to [VisualParams.STANDARD_PARAM_COUNT] (249 bytes) with neutral defaults. */
fun padVisualParams(raw: ByteArray): ByteArray = if (raw.size >= VisualParams.STANDARD_PARAM_COUNT) {
    raw.copyOf()
} else {
    VisualParams.defaultParams().also { padded ->
        if (raw.isNotEmpty()) {
            raw.copyInto(padded, endIndex = minOf(raw.size, padded.size))
        }
    }
}

/**
 * Filter [sliders] by [query] (matching canonical English or resolved localized label/category
 * case-insensitively) and group by canonical category key.
 */
fun filterShapeSliders(
    sliders: List<ShapeSliderSpec>,
    query: String,
    labelResolver: (ShapeSliderSpec) -> String = { it.label },
    categoryResolver: (String) -> String = { it },
): Map<String, List<ShapeSliderSpec>> {
    val trimmed = query.trim()
    val matched = if (trimmed.isEmpty()) {
        sliders
    } else {
        sliders.filter { spec ->
            spec.label.contains(trimmed, ignoreCase = true) ||
                spec.category.contains(trimmed, ignoreCase = true) ||
                labelResolver(spec).contains(trimmed, ignoreCase = true) ||
                categoryResolver(spec.category).contains(trimmed, ignoreCase = true)
        }
    }
    return matched.groupBy { it.category }
}

internal data class EvictedWearableCaches(
    val wearableLoadStates: Map<Pair<WearableType, UUID?>, WearableLoadState>,
    val savedWearables: Map<Pair<WearableType, UUID?>, LLWearable>,
    val draftWearables: Map<Pair<WearableType, UUID?>, LLWearable>,
    val wearableInvalidationRevision: Long,
    val evictedShape: Boolean,
)

internal fun BodyShapeEditorState.evictStaleCleanWearables(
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

package app.linkpoint.viewer.ui

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import java.util.UUID
import kotlin.math.roundToInt

/**
 * High-level body-region lock groups surfaced as quick toggle chips in the two-shape Morph Blender.
 * Each group maps to canonical [VisualParams.SHAPE_CATEGORIES] entries.
 */
enum class ShapeMorphLockGroup(val categories: Set<String>) {
    FACE(setOf("Head", "Eyes", "Ears", "Nose", "Mouth", "Chin")),
    TORSO(setOf("Torso")),
    LEGS(setOf("Legs")),
}

/**
 * Transient two-shape morph blending session state owned inside [BodyShapeEditorState].
 *
 * While [active], scrubbing [blendFactor] previews linear interpolation on [BodyShapeEditorState.previewParams]
 * without mutating [BodyShapeEditorState.params] or [BodyShapeEditorState.dirtySlots] until the
 * resident explicitly commits via [BodyShapeEditorState.onApplyMorphBlend].
 */
data class BodyShapeMorphBlendState(
    val active: Boolean = false,
    val targetItemId: UUID? = null,
    val targetAssetId: UUID? = null,
    val targetName: String? = null,
    val loading: Boolean = false,
    val errorMessage: String? = null,
    val targetWearable: LLWearable? = null,
    val targetParams: ByteArray? = null,
    val targetIsMale: Boolean? = null,
    val blendFactor: Float = 0f,
    val lockedCategories: Set<String> = emptySet(),
    val sexMismatchConfirmed: Boolean = false,
) {
    /** True when the target shape has been fetched cleanly and is ready for interpolation. */
    val isReady: Boolean
        get() = targetParams != null && !loading && errorMessage == null

    /** True when the fetched target shape uses the opposite avatar sex from [currentIsMale]. */
    fun isSexMismatch(currentIsMale: Boolean): Boolean = targetIsMale != null && targetIsMale != currentIsMale

    /** True when scrubbing and Apply Blend are permitted for an avatar with sex [currentIsMale]. */
    fun canScrubOrApply(currentIsMale: Boolean): Boolean = isReady && (!isSexMismatch(currentIsMale) || sexMismatchConfirmed)

    /** True when every category in [group] is currently locked. */
    fun isGroupLocked(group: ShapeMorphLockGroup): Boolean = group.categories.all { it in lockedCategories }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BodyShapeMorphBlendState) return false
        return active == other.active &&
            targetItemId == other.targetItemId &&
            targetAssetId == other.targetAssetId &&
            targetName == other.targetName &&
            loading == other.loading &&
            errorMessage == other.errorMessage &&
            targetWearable == other.targetWearable &&
            targetParams.contentEquals(other.targetParams) &&
            targetIsMale == other.targetIsMale &&
            blendFactor == other.blendFactor &&
            lockedCategories == other.lockedCategories &&
            sexMismatchConfirmed == other.sexMismatchConfirmed
    }

    override fun hashCode(): Int {
        var result = active.hashCode()
        result = 31 * result + (targetItemId?.hashCode() ?: 0)
        result = 31 * result + (targetAssetId?.hashCode() ?: 0)
        result = 31 * result + (targetName?.hashCode() ?: 0)
        result = 31 * result + loading.hashCode()
        result = 31 * result + (errorMessage?.hashCode() ?: 0)
        result = 31 * result + (targetWearable?.hashCode() ?: 0)
        result = 31 * result + (targetParams?.contentHashCode() ?: 0)
        result = 31 * result + (targetIsMale?.hashCode() ?: 0)
        result = 31 * result + blendFactor.hashCode()
        result = 31 * result + lockedCategories.hashCode()
        result = 31 * result + sexMismatchConfirmed.hashCode()
        return result
    }
}

/**
 * Linearly interpolate `WearableType.SHAPE` wire bytes between [sourceParams] and [targetParams]
 * by [blendFactor] (`0f..1f`), skipping any sliders whose category is in [lockedCategories].
 *
 * Non-shape wearable slots (`SKIN`, `HAIR`, clothing layers, etc.) are never modified.
 */
fun blendShapeParams(
    sourceParams: ByteArray,
    targetParams: ByteArray,
    blendFactor: Float,
    lockedCategories: Set<String> = emptySet(),
): ByteArray {
    val src = padVisualParams(sourceParams)
    val t = if (blendFactor.isFinite()) blendFactor.coerceIn(0f, 1f) else 0f
    if (t <= 0f) return src
    val dst = padVisualParams(targetParams)
    val lockedIndices = if (lockedCategories.isEmpty()) {
        emptySet()
    } else {
        VisualParams.EDITABLE_SLIDERS
            .filter { it.category in lockedCategories }
            .mapTo(HashSet()) { it.paramIndex }
    }
    val out = src.copyOf()
    for (idx in VisualParams.wireIndicesFor(WearableType.SHAPE)) {
        if (idx in lockedIndices) continue
        if (idx !in src.indices || idx !in dst.indices) continue
        val a = src[idx].toInt() and 0xFF
        val b = dst[idx].toInt() and 0xFF
        out[idx] = (a + (b - a) * t).roundToInt().coerceIn(0, 255).toByte()
    }
    return out
}

/** Project [blendedParams] onto [sourceWearable] for `WearableType.SHAPE` sliders only. */
internal fun projectBlendedShapeWearable(
    sourceWearable: LLWearable?,
    blendedParams: ByteArray,
): LLWearable? = sourceWearable?.withVisualParams(blendedParams, VisualParams.EDITABLE_SLIDERS)

/** Open the two-shape Morph Blender panel without modifying [BodyShapeEditorState.params] or [BodyShapeEditorState.dirtySlots]. */
fun BodyShapeEditorState.onOpenMorphBlend(): BodyShapeEditorState {
    if (!hydrated) return this
    return copy(
        comparingBaseline = false,
        morphBlend = morphBlend.copy(active = true),
    )
}

/** Close and clear the two-shape Morph Blender without modifying [BodyShapeEditorState.params] or [BodyShapeEditorState.dirtySlots]. */
fun BodyShapeEditorState.onCancelMorphBlend(): BodyShapeEditorState = copy(
    morphBlend = BodyShapeMorphBlendState(),
)

/** Mark a selected inventory target shape as loading without mutating current draft sliders. */
fun BodyShapeEditorState.onMorphTargetLoading(
    itemId: UUID?,
    assetId: UUID,
    name: String,
): BodyShapeEditorState {
    if (!hydrated) return this
    return copy(
        comparingBaseline = false,
        morphBlend = morphBlend.copy(
            active = true,
            targetItemId = itemId,
            targetAssetId = assetId,
            targetName = name,
            loading = true,
            errorMessage = null,
            targetWearable = null,
            targetParams = null,
            targetIsMale = null,
            blendFactor = 0f,
            sexMismatchConfirmed = false,
        ),
    )
}

/** Store a fetched target shape wearable and its projected 249-byte `VisualParams` for live morph preview. */
fun BodyShapeEditorState.onMorphTargetLoaded(
    itemId: UUID?,
    assetId: UUID,
    name: String,
    wearable: LLWearable,
    targetParams: ByteArray,
    initialBlendFactor: Float = 0.35f,
): BodyShapeEditorState {
    if (!hydrated) return this
    val paddedTarget = padVisualParams(targetParams)
    val targetIsMale = VisualParams.isMaleAvatar(paddedTarget)
    val sexMismatch = targetIsMale != isMale
    val safeBlend = if (sexMismatch) 0f else initialBlendFactor.coerceIn(0f, 1f)
    return copy(
        comparingBaseline = false,
        morphBlend = morphBlend.copy(
            active = true,
            targetItemId = itemId,
            targetAssetId = assetId,
            targetName = name,
            loading = false,
            errorMessage = null,
            targetWearable = wearable,
            targetParams = paddedTarget,
            targetIsMale = targetIsMale,
            blendFactor = safeBlend,
            sexMismatchConfirmed = false,
        ),
    )
}

/** Record a target shape download/parse failure while preserving [BodyShapeEditorState.params] and [BodyShapeEditorState.dirtySlots]. */
fun BodyShapeEditorState.onMorphTargetLoadFailed(
    itemId: UUID?,
    assetId: UUID,
    name: String,
    errorMessage: String,
): BodyShapeEditorState = copy(
    morphBlend = morphBlend.copy(
        active = true,
        targetItemId = itemId,
        targetAssetId = assetId,
        targetName = name,
        loading = false,
        errorMessage = errorMessage,
        targetWearable = null,
        targetParams = null,
        targetIsMale = null,
        blendFactor = 0f,
        sexMismatchConfirmed = false,
    ),
)

/** Update the live 0-100% morph blend factor (`0f..1f`) without mutating [BodyShapeEditorState.params]. */
fun BodyShapeEditorState.onMorphBlendFactorChanged(blendFactor: Float): BodyShapeEditorState {
    if (!hydrated || !morphBlend.active || !morphBlend.canScrubOrApply(isMale)) return this
    val clamped = if (blendFactor.isFinite()) blendFactor.coerceIn(0f, 1f) else 0f
    return copy(
        comparingBaseline = false,
        morphBlend = morphBlend.copy(blendFactor = clamped),
    )
}

/** Toggle a single category name in [BodyShapeMorphBlendState.lockedCategories]. */
fun BodyShapeEditorState.onToggleMorphCategoryLock(category: String): BodyShapeEditorState {
    if (!morphBlend.active) return this
    val nextLocked = if (category in morphBlend.lockedCategories) {
        morphBlend.lockedCategories - category
    } else {
        morphBlend.lockedCategories + category
    }
    return copy(morphBlend = morphBlend.copy(lockedCategories = nextLocked))
}

/** Toggle a high-level [ShapeMorphLockGroup] (Face, Torso, Legs) in [BodyShapeMorphBlendState.lockedCategories]. */
fun BodyShapeEditorState.onToggleMorphLockGroup(group: ShapeMorphLockGroup): BodyShapeEditorState {
    if (!morphBlend.active) return this
    val nextLocked = if (morphBlend.isGroupLocked(group)) {
        morphBlend.lockedCategories - group.categories
    } else {
        morphBlend.lockedCategories + group.categories
    }
    return copy(morphBlend = morphBlend.copy(lockedCategories = nextLocked))
}

/** Explicitly confirm blending with an opposite-sex target shape. */
fun BodyShapeEditorState.onConfirmMorphSexMismatch(): BodyShapeEditorState {
    if (!morphBlend.active || !morphBlend.isReady) return this
    return copy(
        morphBlend = morphBlend.copy(sexMismatchConfirmed = true),
    )
}

/** Commit the active morph blend into [BodyShapeEditorState.params] as a single undoable step. */
fun BodyShapeEditorState.onApplyMorphBlend(itemId: UUID? = null): BodyShapeEditorState {
    if (!hydrated || !morphBlend.active || !morphBlend.canScrubOrApply(isMale)) return this
    val target = morphBlend.targetParams ?: return this
    val blended = blendShapeParams(
        sourceParams = params,
        targetParams = target,
        blendFactor = morphBlend.blendFactor,
        lockedCategories = morphBlend.lockedCategories,
    )
    return commitBlendedShapeBytes(blendedShapeParams = blended, itemId = itemId)
}

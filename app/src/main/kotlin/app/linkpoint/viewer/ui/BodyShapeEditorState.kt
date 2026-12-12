package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams

/**
 * Pure state machine for the reactive Body Shape editor.
 *
 * Prevents clobbering the resident's real shape when the editor opens before `AvatarAppearance`
 * arrives, preserves unsaved edits once the user drags a slider, and retains a pre-edit baseline
 * snapshot so Revert restores the resident's actual shape rather than neutral defaults.
 */
internal data class BodyShapeEditorState(
    val hydrated: Boolean = false,
    val dirty: Boolean = false,
    val baselineParams: ByteArray? = null,
    val params: ByteArray = VisualParams.defaultParams(),
    val lastAppearanceRevision: Long = -1L,
) {
    val canRevert: Boolean
        get() = hydrated && baselineParams != null && !params.contentEquals(baselineParams)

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
        if (!dirty && appearance.revision != lastAppearanceRevision) {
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

    fun onRevert(): BodyShapeEditorState {
        val restored = (baselineParams ?: VisualParams.defaultParams()).copyOf()
        return copy(
            params = restored,
            dirty = false,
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

    fun onSyncedToGrid(): BodyShapeEditorState = copy(
        baselineParams = params.copyOf(),
        dirty = false,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BodyShapeEditorState) return false
        return hydrated == other.hydrated &&
            dirty == other.dirty &&
            lastAppearanceRevision == other.lastAppearanceRevision &&
            baselineParams.contentEquals(other.baselineParams) &&
            params.contentEquals(other.params)
    }

    override fun hashCode(): Int {
        var result = hydrated.hashCode()
        result = 31 * result + dirty.hashCode()
        result = 31 * result + (baselineParams?.contentHashCode() ?: 0)
        result = 31 * result + params.contentHashCode()
        result = 31 * result + lastAppearanceRevision.hashCode()
        return result
    }

    companion object {
        fun initial(appearance: AvatarAppearanceState?): BodyShapeEditorState =
            BodyShapeEditorState().onAppearanceUpdate(appearance)
    }
}

/** Pad [raw] VisualParams to [VisualParams.STANDARD_PARAM_COUNT] (249 bytes) with neutral defaults. */
internal fun padVisualParams(raw: ByteArray): ByteArray =
    if (raw.size >= VisualParams.STANDARD_PARAM_COUNT) {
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

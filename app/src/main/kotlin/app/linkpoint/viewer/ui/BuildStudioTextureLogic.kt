package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialEdit
import app.linkpoint.core.scene.MaterialEditorState
import app.linkpoint.core.scene.MaterialFaceState
import app.linkpoint.core.scene.applyEdit
import app.linkpoint.core.scene.buildOverrideDocument
import app.linkpoint.viewer.R
import java.util.UUID
import kotlin.math.roundToInt

/** Mode toggle inside Build Studio's Texture tab. */
enum class TextureEditMode {
    LEGACY,
    PBR,
}

/** Result of preparing a live PBR override edit before sending it to the simulator. */
sealed interface PbrCommitPlan {
    data class Ready(
        val nextState: MaterialEditorState,
        val document: GltfMaterial,
    ) : PbrCommitPlan

    data class Blocked(val reason: PbrBlockReason) : PbrCommitPlan
}

enum class PbrBlockReason {
    IN_FLIGHT,
    MISSING_CAPABILITY,
    NOT_EDITABLE,
    NO_CHANGES,
}

/**
 * Pure, JVM-testable helpers for Build Studio's Texture tab (Legacy rotation + inline glTF PBR editing).
 */
internal object BuildStudioTextureLogic {
    const val MODIFY_MATERIAL_PARAMS_CAP: String = "ModifyMaterialParams"
    val ALL_PRIM_FACES: List<Int> = (0..7).toList()

    /**
     * Converts a radian angle (such as [app.linkpoint.core.scene.FaceAppearance.rotation] in `[0, 2π)`)
     * to normalized degrees in `[-180f, 180f]`.
     */
    fun radiansToNormalizedDegrees(radians: Float): Float {
        if (!radians.isFinite()) return 0f
        val deg = Math.toDegrees(radians.toDouble()).toFloat()
        var wrapped = ((deg + 180f) % 360f + 360f) % 360f - 180f
        if (wrapped == -180f && deg > 0f) wrapped = 180f
        return wrapped.coerceIn(-180f, 180f)
    }

    /** Converts degrees from the Legacy Rotation slider (`-180°..180°`) into radians. */
    fun degreesToRadians(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        return Math.toRadians(degrees.coerceIn(-180f, 180f).toDouble()).toFloat()
    }

    /**
     * Expands the Texture tab's selected face index into non-negative face indices suitable for
     * [app.linkpoint.core.scene.MaterialWriter.isValid] (which rejects negative sides).
     */
    fun resolveTargetFaces(faceIdx: Int): List<Int> =
        if (faceIdx < 0) ALL_PRIM_FACES else listOf(faceIdx)

    /**
     * Resolves which face index to inspect for PBR material state when `All Faces` (`faceIdx < 0`)
     * is selected: prefers the first face in `0..7` with an assigned non-NIL material ID, or `0`.
     */
    fun resolveInspectionFaceIndex(faceIdx: Int, materialIds: List<UUID>): Int {
        if (faceIdx >= 0) return faceIdx
        val firstAssigned = materialIds.indexOfFirst { it != Llsd.NIL_UUID }
        return if (firstAssigned in 0..7) firstAssigned else 0
    }

    /** Returns the face's base glTF material ID, or null if absent or [Llsd.NIL_UUID]. */
    fun resolveFaceMaterialId(materialIds: List<UUID>, faceIndex: Int): UUID? {
        if (faceIndex < 0) return null
        val id = materialIds.getOrNull(faceIndex) ?: return null
        return id.takeIf { it != Llsd.NIL_UUID }
    }

    /** Parses a required UUID string (e.g. Base Material UUID). Returns null if blank or malformed. */
    fun parseRequiredUuid(input: String): UUID? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        return runCatching { UUID.fromString(trimmed) }.getOrNull()
    }

    /**
     * Parses an optional PBR texture slot UUID string:
     * - Blank string -> `Result.success(null)` (clears the slot)
     * - Valid UUID -> `Result.success(uuid)`
     * - Invalid non-blank string -> `Result.failure(...)`
     */
    fun parseOptionalUuid(input: String): Result<UUID?> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return Result.success(null)
        return runCatching { UUID.fromString(trimmed) }
    }

    /** True when the current region advertises the `ModifyMaterialParams` capability. */
    fun hasModifyMaterialCapability(capabilities: Map<String, String>): Boolean =
        !capabilities[MODIFY_MATERIAL_PARAMS_CAP].isNullOrBlank()

    /** True when PBR override controls should accept edits. */
    fun canCommitPbrEdit(
        editorState: MaterialEditorState,
        hasCapability: Boolean,
        commitInFlight: Boolean,
    ): Boolean = editorState.editable && hasCapability && !commitInFlight

    /**
     * Applies [edit] through [applyEdit] and builds the merged override document via
     * [buildOverrideDocument], enforcing the in-flight, capability, and editable guards.
     */
    fun preparePbrCommit(
        editorState: MaterialEditorState,
        edit: MaterialEdit,
        hasCapability: Boolean,
        commitInFlight: Boolean,
    ): PbrCommitPlan {
        if (commitInFlight) return PbrCommitPlan.Blocked(PbrBlockReason.IN_FLIGHT)
        if (!hasCapability) return PbrCommitPlan.Blocked(PbrBlockReason.MISSING_CAPABILITY)
        if (!editorState.editable) return PbrCommitPlan.Blocked(PbrBlockReason.NOT_EDITABLE)
        val nextState = applyEdit(editorState, edit)
        val doc = buildOverrideDocument(nextState)
            ?: return PbrCommitPlan.Blocked(PbrBlockReason.NO_CHANGES)
        return PbrCommitPlan.Ready(nextState = nextState, document = doc)
    }

    @StringRes
    fun faceStateLabelRes(state: MaterialFaceState): Int = when (state) {
        MaterialFaceState.NO_MATERIAL -> R.string.world_build_studio_pbr_state_no_material
        MaterialFaceState.BLANK -> R.string.world_build_studio_pbr_state_blank
        MaterialFaceState.BASE_ONLY -> R.string.world_build_studio_pbr_state_base_only
        MaterialFaceState.OVERRIDE -> R.string.world_build_studio_pbr_state_override
    }

    fun formatTargetFaceLabel(faceIdx: Int): String =
        if (faceIdx < 0) "All Faces" else "Face F$faceIdx"

    fun channelTo255(value: Float): Int =
        (value.coerceIn(0f, 1f) * 255f).roundToInt()
}

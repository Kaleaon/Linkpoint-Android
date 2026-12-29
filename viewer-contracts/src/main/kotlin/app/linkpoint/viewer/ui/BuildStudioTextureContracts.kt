package app.linkpoint.viewer.ui

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureTransform
import java.util.UUID
import kotlin.math.abs

/**
 * In-session clipboard snapshot of legacy face appearance parameters.
 * Deliberately excludes per-face Shared Media (`hasMedia`, `mediaReservedFlags`) and `materialId`
 * so pasting onto a target face never overwrites its media or Blinn-Phong material assignment.
 */
data class CopiedFaceParameters(
    val textureId: UUID,
    val color: FloatArray,
    val repeatU: Float,
    val repeatV: Float,
    val offsetU: Float,
    val offsetV: Float,
    val rotation: Float,
    val glow: Float,
    val fullbright: Boolean,
    val bumpiness: Int,
    val shininess: Int,
    val texGen: Int,
) {
    override fun equals(other: Any?): Boolean = other is CopiedFaceParameters &&
        textureId == other.textureId &&
        color.contentEquals(other.color) &&
        repeatU == other.repeatU &&
        repeatV == other.repeatV &&
        offsetU == other.offsetU &&
        offsetV == other.offsetV &&
        rotation == other.rotation &&
        glow == other.glow &&
        fullbright == other.fullbright &&
        bumpiness == other.bumpiness &&
        shininess == other.shininess &&
        texGen == other.texGen

    override fun hashCode(): Int {
        var result = textureId.hashCode()
        result = 31 * result + color.contentHashCode()
        result = 31 * result + repeatU.hashCode()
        result = 31 * result + repeatV.hashCode()
        result = 31 * result + offsetU.hashCode()
        result = 31 * result + offsetV.hashCode()
        result = 31 * result + rotation.hashCode()
        result = 31 * result + glow.hashCode()
        result = 31 * result + fullbright.hashCode()
        result = 31 * result + bumpiness
        result = 31 * result + shininess
        result = 31 * result + texGen
        return result
    }
}

/** Typed status banner state for Build Studio (distinguishes error vs success styling). */
data class BuildStudioStatus(
    val message: String,
    val isError: Boolean = false,
)

/**
 * Pure `:core`-only Build Studio texture/material helpers shared across `:viewer-ui-state`
 * and `:viewer-host` without coupling UI state to `:viewer-host`.
 */
object BuildStudioTextureContracts {
    const val MODIFY_MATERIAL_PARAMS_CAP: String = "ModifyMaterialParams"
    const val OBJECT_MEDIA_CAP: String = "ObjectMedia"
    const val RENDER_MATERIALS_CAP: String = "RenderMaterials"
    const val DEFAULT_PRIM_FACE_COUNT: Int = SimObject.DEFAULT_MAX_FACES

    fun resolveTargetFaces(faceIdx: Int, faceCount: Int = DEFAULT_PRIM_FACE_COUNT): List<Int> {
        val count = faceCount.coerceAtLeast(1)
        return if (faceIdx < 0) (0 until count).toList() else listOf(faceIdx.coerceIn(0, count - 1))
    }

    fun resolveFaceMaterialId(materialIds: List<UUID>, faceIndex: Int): UUID? {
        if (faceIndex < 0) return null
        val id = materialIds.getOrNull(faceIndex) ?: return null
        return id.takeIf { it != Llsd.NIL_UUID }
    }

    fun hasModifyMaterialCapability(capabilities: Map<String, String>): Boolean = !capabilities[MODIFY_MATERIAL_PARAMS_CAP].isNullOrBlank()

    fun hasObjectMediaCapability(capabilities: Map<String, String>): Boolean = !capabilities[OBJECT_MEDIA_CAP].isNullOrBlank()

    fun hasRenderMaterialsCapability(capabilities: Map<String, String>): Boolean = !capabilities[RENDER_MATERIALS_CAP].isNullOrBlank()

    fun isDefaultLegacyMaterial(material: LegacyMaterial): Boolean = material.normMap == null &&
        material.specMap == null &&
        material.diffuseAlphaMode == LegacyAlphaMode.BLEND &&
        material.alphaMaskCutoff == 0 &&
        material.specExp == LegacyMaterial.DEFAULT_SPEC_EXP &&
        material.envIntensity == LegacyMaterial.DEFAULT_ENV_INTENSITY &&
        material.normTransform == TextureTransform() &&
        material.specTransform == TextureTransform() &&
        abs(material.specColorR - 1f) < 1e-4f &&
        abs(material.specColorG - 1f) < 1e-4f &&
        abs(material.specColorB - 1f) < 1e-4f

    fun copyFaceParameters(face: FaceAppearance): CopiedFaceParameters = CopiedFaceParameters(
        textureId = face.textureId,
        color = floatArrayOf(
            face.color.getOrNull(0) ?: 1f,
            face.color.getOrNull(1) ?: 1f,
            face.color.getOrNull(2) ?: 1f,
            face.color.getOrNull(3) ?: 1f,
        ),
        repeatU = face.repeatU,
        repeatV = face.repeatV,
        offsetU = face.offsetU,
        offsetV = face.offsetV,
        rotation = face.rotation,
        glow = face.glow,
        fullbright = face.fullbright,
        bumpiness = face.bumpiness and FaceAppearance.TEM_BUMP_MASK,
        shininess = face.shininess and FaceAppearance.TEM_SHINY_MASK,
        texGen = face.texGen and FaceAppearance.TEM_TEX_GEN_MASK,
    )
}

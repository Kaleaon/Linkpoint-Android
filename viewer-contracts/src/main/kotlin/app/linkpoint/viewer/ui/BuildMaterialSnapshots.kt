package app.linkpoint.viewer.ui

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import java.util.UUID

data class BuildLegacyMaterialSnapshot(
    val faces: Map<Int, LegacyMaterial> = emptyMap(),
)

data class BuildPbrMaterialSnapshot(
    val baseMaterialIds: Map<Int, UUID> = emptyMap(),
    val overrides: Map<Int, GltfMaterial> = emptyMap(),
) {
    companion object {
        fun from(
            obj: SimObject?,
            faceOverrides: Map<Int, MaterialOverride>? = null,
            baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
        ): BuildPbrMaterialSnapshot {
            if (obj == null) return BuildPbrMaterialSnapshot()
            val baseIds = LinkedHashMap<Int, UUID>()
            obj.materialIds.forEachIndexed { idx, id ->
                if (id != Llsd.NIL_UUID) {
                    baseIds[idx] = id
                }
            }
            val resolvedOverrides = LinkedHashMap<Int, GltfMaterial>()
            faceOverrides?.forEach { (face, override) ->
                val baseId = baseIds[face]
                val baseMat = baseId?.let(baseMaterialLookup)
                resolvedOverrides[face] = ResolvedPbr.resolve(baseMat, override).toGltfMaterial()
            }
            return BuildPbrMaterialSnapshot(
                baseMaterialIds = baseIds,
                overrides = resolvedOverrides,
            )
        }
    }
}

data class BuildTextureSnapshot(
    val default: FaceAppearance,
    val explicitFaces: Map<Int, FaceAppearance>,
) {
    fun toTextureEntry(): TextureEntry = TextureEntry(default, explicitFaces)

    companion object {
        fun from(te: TextureEntry?): BuildTextureSnapshot {
            val entry = te ?: TextureEntry(
                FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            )
            val faceMap = entry.explicitFaces.associateWith { entry.face(it) }
            return BuildTextureSnapshot(default = entry.default, explicitFaces = faceMap)
        }
    }
}

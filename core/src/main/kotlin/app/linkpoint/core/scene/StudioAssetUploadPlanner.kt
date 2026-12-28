package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PrimforgeProject
import java.util.UUID

/**
 * Capability-aware upload plan for a [PrimforgeProject]: distinct uploadable texture UUIDs,
 * distinct uploadable glTF PBR material UUIDs, and the resolved [GltfMaterial] map combining
 * prim-referenced [PrimforgeProject.pbrMaterials] with parsed referenced
 * [PfsAssetKind.GLTF_MATERIAL] entries from [PrimforgeProject.assets].
 */
data class StudioAssetUploadPlan(
    val textureIds: List<UUID>,
    val materialIds: List<UUID>,
    val resolvedPbrMaterials: Map<UUID, GltfMaterial>,
)

/**
 * Computes the capability-aware upload plan for [PrimforgeProject], resolving only
 * prim-referenced PBR materials and parsing each referenced asset-only
 * [PfsAssetKind.GLTF_MATERIAL] entry at most once when [includePbrMaterials] is true.
 */
fun PrimforgeProject.planAssetUploads(
    includePbrMaterials: Boolean = true,
    includeLegacyMaterials: Boolean = true,
): StudioAssetUploadPlan {
    val seenTextures = LinkedHashSet<UUID>()
    val seenMaterials = LinkedHashSet<UUID>()
    val resolvedPbrMaterials = LinkedHashMap<UUID, GltfMaterial>()
    val attemptedAssetMaterials = HashSet<UUID>()

    fun considerTexture(uuid: UUID?) {
        if (uuid == null || uuid == Llsd.NIL_UUID) return
        val isLocal = LocalTextureRegistry.isLocalTextureId(uuid)
        val isBundledTexture = assets[uuid]?.kind == PfsAssetKind.TEXTURE
        if (isLocal || isBundledTexture) {
            val _ = seenTextures.add(uuid)
        }
    }

    for (prim in prims) {
        prim.textures?.let { te ->
            considerTexture(te.default.textureId)
            for (faceIdx in te.explicitFaces) {
                considerTexture(te.face(faceIdx).textureId)
            }
        }
        considerTexture(prim.lightImage?.texture)
        if (includePbrMaterials) {
            for (matId in prim.materialIds) {
                if (matId == Llsd.NIL_UUID) continue
                val pbrMaterial = pbrMaterials[matId]
                val asset = assets[matId]
                val isBundled = pbrMaterial != null || asset?.kind == PfsAssetKind.GLTF_MATERIAL
                if (isBundled) {
                    val _ = seenMaterials.add(matId)
                }
                if (matId !in resolvedPbrMaterials) {
                    if (pbrMaterial != null) {
                        resolvedPbrMaterials[matId] = pbrMaterial
                    } else if (
                        asset?.kind == PfsAssetKind.GLTF_MATERIAL &&
                        asset.bytes.isNotEmpty() &&
                        attemptedAssetMaterials.add(matId)
                    ) {
                        runCatching { GltfMaterial.parseGltf(String(asset.bytes, Charsets.UTF_8)) }
                            .getOrNull()
                            ?.let { parsed -> resolvedPbrMaterials[matId] = parsed }
                    }
                }
            }
            for (override in prim.faceMaterialOverrides.values) {
                for (texId in override.textures) {
                    considerTexture(texId)
                }
            }
        }
        if (includeLegacyMaterials) {
            for (legacyMaterial in prim.faceLegacyMaterials.values) {
                considerTexture(legacyMaterial.normMap)
                considerTexture(legacyMaterial.specMap)
            }
        }
    }

    if (includePbrMaterials) {
        for (material in resolvedPbrMaterials.values) {
            for (texId in material.referencedTextureIds()) {
                considerTexture(texId)
            }
        }
    }

    return StudioAssetUploadPlan(
        textureIds = seenTextures.toList(),
        materialIds = seenMaterials.toList(),
        resolvedPbrMaterials = resolvedPbrMaterials,
    )
}

/**
 * Distinct uploadable texture UUIDs referenced by [PrimforgeProject] prims, spotlights,
 * (when [includePbrMaterials] is true) PBR materials and face overrides, and
 * (when [includeLegacyMaterials] is true) legacy Blinn-Phong face materials.
 */
fun PrimforgeProject.referencedUploadableTextureIds(
    includeLegacyMaterials: Boolean = true,
    includePbrMaterials: Boolean = true,
): List<UUID> = planAssetUploads(
    includePbrMaterials = includePbrMaterials,
    includeLegacyMaterials = includeLegacyMaterials,
).textureIds

/**
 * Distinct glTF PBR material UUIDs referenced by [PrimforgeProject] prims that are bundled for
 * upload when [includePbrMaterials] is true.
 */
fun PrimforgeProject.referencedUploadableMaterialIds(
    includePbrMaterials: Boolean = true,
): List<UUID> = planAssetUploads(
    includePbrMaterials = includePbrMaterials,
    includeLegacyMaterials = false,
).materialIds

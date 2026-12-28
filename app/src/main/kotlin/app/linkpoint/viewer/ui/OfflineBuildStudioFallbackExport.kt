package app.linkpoint.viewer.ui

import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import java.util.UUID

/**
 * Builds a [PrimforgeProject] snapshot for controller-less fallback export and outbox staging in
 * [OfflineBuildStudioScreen], preserving retained PBR materials, resolved base materials,
 * local textures referenced by prims and PBR materials, and retained non-texture assets.
 */
internal suspend fun buildFallbackPrimforgeProject(
    projectName: String,
    state: OfflineBuildStudioState,
    textureStore: LocalTextureStore?,
    retainedPbrMaterials: Map<UUID, GltfMaterial>,
    retainedNonTextureAssets: Map<UUID, PfsBundledAsset>,
    baseMaterialLookup: (suspend (UUID) -> GltfMaterial?)?,
): PrimforgeProject {
    val snapshotPrims = state.buildLocalScenePrims()
    val pbrMaterials = LinkedHashMap<UUID, GltfMaterial>(retainedPbrMaterials)
    if (baseMaterialLookup != null) {
        for (prim in snapshotPrims) {
            for (matId in prim.materialIds) {
                if (matId != Llsd.NIL_UUID && matId !in pbrMaterials) {
                    baseMaterialLookup(matId)?.let { pbrMaterials[matId] = it }
                }
            }
        }
    }
    val textureAssets = if (textureStore != null) {
        LocalScenePrimMapper.collectReferencedLocalTextureAssets(
            prims = snapshotPrims,
            textureStore = textureStore,
            pbrMaterials = pbrMaterials,
        )
    } else {
        emptyMap()
    }
    val mergedAssets = LinkedHashMap<UUID, PfsBundledAsset>(
        retainedNonTextureAssets.size + textureAssets.size,
    )
    mergedAssets.putAll(retainedNonTextureAssets)
    mergedAssets.putAll(textureAssets)
    return PrimforgeProject(
        manifest = PfsManifest(projectName = projectName),
        regionName = projectName,
        prims = snapshotPrims,
        pbrMaterials = pbrMaterials,
        assets = mergedAssets,
    )
}

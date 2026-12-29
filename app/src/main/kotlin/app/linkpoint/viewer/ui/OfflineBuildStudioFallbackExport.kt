package app.linkpoint.viewer.ui

import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import java.util.UUID

/**
 * Builds a [PrimforgeProject] snapshot for controller-less fallback export and outbox staging in
 * [OfflineBuildStudioScreen], preserving live retained PBR materials, resolved base materials,
 * local textures referenced by prims and live PBR materials, and live retained bundled assets.
 */
internal suspend fun buildFallbackPrimforgeProject(
    projectName: String,
    state: OfflineBuildStudioState,
    textureStore: LocalTextureStore?,
    retainedPbrMaterials: Map<UUID, GltfMaterial>,
    retainedBundledAssets: Map<UUID, PfsBundledAsset>,
    baseMaterialLookup: (suspend (UUID) -> GltfMaterial?)?,
): PrimforgeProject {
    val (snapshotPrims, bakedMeshAssets) = bakeEditableMeshesForProject(
        prims = state.buildLocalScenePrims(),
        editableMeshes = state.editableMeshSnapshot(),
    )
    val candidatePbrMaterials = LinkedHashMap<UUID, GltfMaterial>(retainedPbrMaterials)
    if (baseMaterialLookup != null) {
        for (matId in PrimforgeProjectCodec.collectReferencedMaterialIds(snapshotPrims)) {
            if (matId !in candidatePbrMaterials) {
                baseMaterialLookup(matId)?.let { candidatePbrMaterials[matId] = it }
            }
        }
    }
    val liveRefs = PrimforgeProjectCodec.collectLiveAssetReferences(
        prims = snapshotPrims,
        pbrMaterials = candidatePbrMaterials,
    )
    val livePbrMaterials = liveRefs.pbrMaterials
    val liveAssetIds = liveRefs.referencedAssetIds
    val liveRetainedAssets = LinkedHashMap<UUID, PfsBundledAsset>()
    for ((id, asset) in retainedBundledAssets) {
        if (id in liveAssetIds) {
            liveRetainedAssets[id] = asset
        }
    }
    val textureAssets = if (textureStore != null) {
        LocalScenePrimMapper.collectReferencedLocalTextureAssets(
            prims = snapshotPrims,
            textureStore = textureStore,
            pbrMaterials = livePbrMaterials,
        )
    } else {
        emptyMap()
    }
    val taskTextAssets = PrimforgeProjectCodec.collectTaskInventoryTextAssets(
        prims = snapshotPrims,
        taskAssetTexts = state.taskAssetTextsSnapshot(),
    )
    val mergedAssets = LinkedHashMap<UUID, PfsBundledAsset>(
        liveRetainedAssets.size + textureAssets.size + bakedMeshAssets.size + taskTextAssets.size,
    )
    mergedAssets.putAll(liveRetainedAssets)
    mergedAssets.putAll(textureAssets)
    mergedAssets.putAll(bakedMeshAssets)
    mergedAssets.putAll(taskTextAssets)
    return PrimforgeProject(
        manifest = PfsManifest(projectName = projectName),
        regionName = projectName,
        prims = snapshotPrims,
        pbrMaterials = livePbrMaterials,
        assets = mergedAssets,
        workspaceSettings = state.snapshotWorkspaceSettings(),
    )
}

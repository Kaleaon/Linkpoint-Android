package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.sim.StudioProjectStore
import java.util.UUID

/**
 * Restored offline scene state extracted from persisted [LocalScenePrim] records, separating
 * [SimObject] geometry/appearance from per-prim metadata, staged contents, PBR overrides,
 * legacy Blinn-Phong face materials, linkset order, and standalone prim names.
 */
data class RestoredSceneSnapshot(
    val objects: List<SimObject>,
    val inspectInfoByLocalId: Map<Long, ObjectInspectInfo>,
    val taskInventoryByLocalId: Map<Long, List<TaskInventoryItem>>,
    val faceMaterialOverridesByLocalId: Map<Long, Map<Int, MaterialOverride>>,
    val faceLegacyMaterialsByLocalId: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
    val linkOrderByLocalId: Map<Long, Int> = emptyMap(),
    val primNameByLocalId: Map<Long, String> = emptyMap(),
)

/**
 * Pure-Kotlin lossless mappers between in-memory [SimObject] scene entries and serializable
 * [LocalScenePrim] records used by [PrimforgeProjectCodec] and [StudioProjectStore].
 */
object LocalScenePrimMapper {

    /** Convert a [SimObject] into a [LocalScenePrim] suitable for `.pfs` persistence. */
    fun toLocalScenePrim(
        obj: SimObject,
        name: String? = null,
        linkOrder: Int = 0,
        inspectInfo: ObjectInspectInfo? = null,
        taskInventory: List<TaskInventoryItem> = emptyList(),
        faceMaterialOverrides: Map<Int, MaterialOverride> = emptyMap(),
        faceLegacyMaterials: Map<Int, LegacyMaterial> = emptyMap(),
    ): LocalScenePrim {
        val resolvedName = name?.takeIf { it.isNotBlank() }
            ?: inspectInfo?.name?.takeIf { it.isNotBlank() }
            ?: "Prim #${obj.localId}"
        return LocalScenePrim(
            localId = obj.localId,
            name = resolvedName,
            x = obj.position.x,
            y = obj.position.y,
            z = obj.position.z,
            sx = obj.scale.x,
            sy = obj.scale.y,
            sz = obj.scale.z,
            fullId = obj.fullId ?: UUID(0L, obj.localId),
            parentId = obj.parentId,
            linkOrder = linkOrder,
            rotation = obj.rotation,
            params = obj.params,
            textures = obj.textures,
            materialIds = obj.materialIds,
            light = obj.light,
            lightImage = obj.lightImage,
            flexible = obj.flexible,
            physicsData = obj.physicsData,
            sculpt = obj.sculpt,
            reflectionProbe = obj.reflectionProbe,
            textureAnim = obj.textureAnim,
            particles = obj.particles,
            isAnimesh = obj.isAnimesh,
            pcode = obj.pcode,
            treeSpecies = obj.treeSpecies,
            physicalMaterial = obj.physicalMaterial and PhysicalMaterial.MASK,
            clickAction = obj.clickAction,
            updateFlags = obj.updateFlags,
            text = obj.text,
            textColor = obj.textColor,
            mediaEntries = obj.mediaEntries,
            inspectInfo = inspectInfo,
            taskInventory = taskInventory,
            faceMaterialOverrides = faceMaterialOverrides,
            faceLegacyMaterials = faceLegacyMaterials,
        )
    }

    /** Convert a [LocalScenePrim] back into an offline [SimObject]. */
    fun toSimObject(prim: LocalScenePrim): SimObject = SimObject(
        localId = prim.localId,
        fullId = prim.fullId,
        parentId = prim.parentId,
        pcode = prim.pcode,
        treeSpecies = prim.treeSpecies,
        physicalMaterial = prim.physicalMaterial and PhysicalMaterial.MASK,
        clickAction = prim.clickAction,
        scale = Vec3(prim.sx, prim.sy, prim.sz),
        position = Vec3(prim.x, prim.y, prim.z),
        rotation = prim.rotation,
        params = prim.params,
        textures = prim.textures,
        materialIds = prim.materialIds,
        mediaEntries = prim.mediaEntries,
        light = prim.light,
        lightImage = prim.lightImage,
        reflectionProbe = prim.reflectionProbe,
        sculpt = prim.sculpt,
        hasFlexible = prim.flexible != null,
        flexible = prim.flexible,
        textureAnim = prim.textureAnim,
        isAnimesh = prim.isAnimesh,
        text = prim.text,
        textColor = prim.textColor,
        particles = prim.particles,
        updateFlags = prim.updateFlags,
        physicsData = prim.physicsData,
    )

    /**
     * Extract offline [SimObject]s along with per-prim [ObjectInspectInfo], [TaskInventoryItem]
     * lists, per-face PBR [MaterialOverride] maps, per-face [LegacyMaterial] maps, child
     * `linkOrder` values, and standalone prim names for restoration into Build Studio state.
     */
    fun restoreSceneSnapshot(prims: List<LocalScenePrim>): RestoredSceneSnapshot {
        val objects = ArrayList<SimObject>(prims.size)
        val inspectInfoByLocalId = LinkedHashMap<Long, ObjectInspectInfo>()
        val taskInventoryByLocalId = LinkedHashMap<Long, List<TaskInventoryItem>>()
        val faceMaterialOverridesByLocalId = LinkedHashMap<Long, Map<Int, MaterialOverride>>()
        val faceLegacyMaterialsByLocalId = LinkedHashMap<Long, Map<Int, LegacyMaterial>>()
        val linkOrderByLocalId = LinkedHashMap<Long, Int>()
        val primNameByLocalId = LinkedHashMap<Long, String>()
        for (prim in prims) {
            objects += toSimObject(prim)
            if (prim.linkOrder > 0) {
                linkOrderByLocalId[prim.localId] = prim.linkOrder
            }
            prim.name
                .takeIf { it.isNotBlank() && it != "Prim #${prim.localId}" }
                ?.let { primNameByLocalId[prim.localId] = it }
            prim.inspectInfo?.let { inspectInfoByLocalId[prim.localId] = it }
            if (prim.taskInventory.isNotEmpty()) {
                taskInventoryByLocalId[prim.localId] = prim.taskInventory
            }
            if (prim.faceMaterialOverrides.isNotEmpty()) {
                faceMaterialOverridesByLocalId[prim.localId] = prim.faceMaterialOverrides
            }
            if (prim.faceLegacyMaterials.isNotEmpty()) {
                faceLegacyMaterialsByLocalId[prim.localId] = prim.faceLegacyMaterials
            }
        }
        return RestoredSceneSnapshot(
            objects = objects,
            inspectInfoByLocalId = inspectInfoByLocalId,
            taskInventoryByLocalId = taskInventoryByLocalId,
            faceMaterialOverridesByLocalId = faceMaterialOverridesByLocalId,
            faceLegacyMaterialsByLocalId = faceLegacyMaterialsByLocalId,
            linkOrderByLocalId = linkOrderByLocalId,
            primNameByLocalId = primNameByLocalId,
        )
    }

    /**
     * Collect all synthetic local texture PNG files referenced by [prims] (legacy faces, light
     * projector image, sculpt map, particle texture, per-face PBR overrides) and [pbrMaterials]
     * from [textureStore] so they can be bundled into [PrimforgeProject.assets].
     */
    fun collectReferencedLocalTextureAssets(
        prims: List<LocalScenePrim>,
        textureStore: LocalTextureStore,
        pbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
    ): Map<UUID, PfsBundledAsset> {
        val referencedIds = LinkedHashSet<UUID>()
        fun addIfLocal(id: UUID?) {
            if (id != null && LocalTextureRegistry.isLocalTextureId(id)) {
                referencedIds += id
            }
        }
        for (prim in prims) {
            prim.textures?.let { entry ->
                addIfLocal(entry.default.textureId)
                for (faceIdx in entry.explicitFaces) {
                    addIfLocal(entry.face(faceIdx).textureId)
                }
            }
            addIfLocal(prim.lightImage?.texture)
            addIfLocal(prim.sculpt?.assetId)
            addIfLocal(prim.particles?.textureId)
            for (override in prim.faceMaterialOverrides.values) {
                for (texId in override.textures) {
                    addIfLocal(texId)
                }
            }
            for (legacyMaterial in prim.faceLegacyMaterials.values) {
                addIfLocal(legacyMaterial.normMap)
                addIfLocal(legacyMaterial.specMap)
            }
        }
        for (material in pbrMaterials.values) {
            for (texId in material.referencedTextureIds()) {
                addIfLocal(texId)
            }
        }
        if (referencedIds.isEmpty()) return emptyMap()
        val bundled = LinkedHashMap<UUID, PfsBundledAsset>(referencedIds.size)
        for (id in referencedIds) {
            val pngBytes = textureStore.readPngBytes(id) ?: continue
            if (pngBytes.isEmpty()) continue
            bundled[id] = PfsBundledAsset(
                id = id,
                extension = "png",
                bytes = pngBytes,
                kind = PfsAssetKind.TEXTURE,
            )
        }
        return bundled
    }

    /**
     * Returns true when [asset] is a synthetic local PNG texture managed by [StudioLocalAssetStore].
     * Non-local textures and non-PNG assets (e.g. J2K) must be retained in project metadata rather
     * than delegated to [StudioLocalAssetStore].
     */
    fun isManagedLocalPngTexture(id: UUID, asset: PfsBundledAsset): Boolean = LocalTextureRegistry.isLocalTextureId(id) &&
        asset.kind == PfsAssetKind.TEXTURE &&
        asset.extension.equals("png", ignoreCase = true)

    /**
     * Re-register extracted local texture PNG entries from [project] into [assetStore], preserving
     * their synthetic local texture UUIDs so restored prim faces resolve immediately.
     *
     * @return Number of local textures registered or confirmed present in [assetStore].
     */
    fun restoreBundledLocalTextures(
        project: PrimforgeProject,
        assetStore: StudioLocalAssetStore,
    ): Int {
        var restored = 0
        for ((id, asset) in project.assets) {
            if (!isManagedLocalPngTexture(id, asset) || asset.bytes.isEmpty()) continue
            val displayName = "Local ${id.toString().take(8)}"
            val entry = assetStore.importBundledPng(
                id = id,
                displayName = displayName,
                pngBytes = asset.bytes,
            )
            if (entry != null) {
                restored++
            }
        }
        return restored
    }
}

fun SimObject.toLocalScenePrim(
    name: String? = null,
    linkOrder: Int = 0,
    inspectInfo: ObjectInspectInfo? = null,
    taskInventory: List<TaskInventoryItem> = emptyList(),
    faceMaterialOverrides: Map<Int, MaterialOverride> = emptyMap(),
    faceLegacyMaterials: Map<Int, LegacyMaterial> = emptyMap(),
): LocalScenePrim = LocalScenePrimMapper.toLocalScenePrim(
    obj = this,
    name = name,
    linkOrder = linkOrder,
    inspectInfo = inspectInfo,
    taskInventory = taskInventory,
    faceMaterialOverrides = faceMaterialOverrides,
    faceLegacyMaterials = faceLegacyMaterials,
)

fun LocalScenePrim.toSimObject(): SimObject = LocalScenePrimMapper.toSimObject(this)

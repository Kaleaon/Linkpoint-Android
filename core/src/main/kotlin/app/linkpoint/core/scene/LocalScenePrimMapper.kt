package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.sim.StudioProjectStore
import java.util.UUID

/**
 * Pure-Kotlin lossless mappers between in-memory [SimObject] scene entries and serializable
 * [LocalScenePrim] records used by [PrimforgeProjectCodec] and [StudioProjectStore].
 */
object LocalScenePrimMapper {

    /** Convert a [SimObject] into a [LocalScenePrim] suitable for `.pfs` persistence. */
    fun toLocalScenePrim(
        obj: SimObject,
        name: String = "Prim #${obj.localId}",
        linkOrder: Int = 0,
    ): LocalScenePrim = LocalScenePrim(
        localId = obj.localId,
        name = name,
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
        clickAction = obj.clickAction,
        updateFlags = obj.updateFlags,
        text = obj.text,
        textColor = obj.textColor,
    )

    /** Convert a [LocalScenePrim] back into an offline [SimObject]. */
    fun toSimObject(prim: LocalScenePrim): SimObject = SimObject(
        localId = prim.localId,
        fullId = prim.fullId,
        parentId = prim.parentId,
        pcode = prim.pcode,
        clickAction = prim.clickAction,
        scale = Vec3(prim.sx, prim.sy, prim.sz),
        position = Vec3(prim.x, prim.y, prim.z),
        rotation = prim.rotation,
        params = prim.params,
        textures = prim.textures,
        materialIds = prim.materialIds,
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
     * Collect all synthetic local texture PNG files referenced by [prims]' face appearances from
     * [textureStore] so they can be bundled into [PrimforgeProject.assets].
     */
    fun collectReferencedLocalTextureAssets(
        prims: List<LocalScenePrim>,
        textureStore: LocalTextureStore,
    ): Map<UUID, PfsBundledAsset> {
        val referencedIds = LinkedHashSet<UUID>()
        for (prim in prims) {
            val entry = prim.textures ?: continue
            if (LocalTextureRegistry.isLocalTextureId(entry.default.textureId)) {
                val _ = referencedIds.add(entry.default.textureId)
            }
            for (faceIdx in entry.explicitFaces) {
                val face = entry.face(faceIdx)
                if (LocalTextureRegistry.isLocalTextureId(face.textureId)) {
                    val _ = referencedIds.add(face.textureId)
                }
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
            if (!LocalTextureRegistry.isLocalTextureId(id)) continue
            val isPngTexture = asset.kind == PfsAssetKind.TEXTURE ||
                asset.extension.equals("png", ignoreCase = true)
            if (!isPngTexture || asset.bytes.isEmpty()) continue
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
    name: String = "Prim #$localId",
    linkOrder: Int = 0,
): LocalScenePrim = LocalScenePrimMapper.toLocalScenePrim(this, name = name, linkOrder = linkOrder)

fun LocalScenePrim.toSimObject(): SimObject = LocalScenePrimMapper.toSimObject(this)

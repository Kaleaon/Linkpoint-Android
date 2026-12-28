package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PrimforgeProject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal fun StudioPlanRezCoordinator.hasMemberParentedToOtherRoot(rootFirstIds: List<Long>): Boolean {
    if (rootFirstIds.isEmpty()) return false
    val rootLiveId = rootFirstIds.first()
    val liveRoot = session.scene.get(rootLiveId)
    if (liveRoot != null && liveRoot.parentId != 0L) return true
    for (childLiveId in rootFirstIds.drop(1)) {
        val liveChild = session.scene.get(childLiveId)
        if (liveChild != null && liveChild.parentId != 0L && liveChild.parentId != rootLiveId) {
            return true
        }
    }
    return false
}

internal fun StudioPlanRezCoordinator.isLinksetConfirmedInScene(rootFirstIds: List<Long>): Boolean {
    if (rootFirstIds.size < 2) return true
    val rootLiveId = rootFirstIds.first()
    return rootFirstIds.drop(1).all { childLiveId ->
        session.scene.get(childLiveId)?.parentId == rootLiveId
    }
}

internal suspend fun StudioPlanRezCoordinator.awaitLinksetConfirmed(
    rootFirstIds: List<Long>,
    expectedRegionId: String,
): Boolean {
    if (isLinksetConfirmedInScene(rootFirstIds)) return true
    return withTimeoutOrNull(rezObjectTimeoutMs) {
        val _ = combine(
            session.state,
            session.region,
            session.scene.structuralRevision,
        ) { connState, regionInfo, _ ->
            connState to regionInfo
        }.first { (connState, regionInfo) ->
            connState != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(regionInfo) != expectedRegionId ||
                isLinksetConfirmedInScene(rootFirstIds)
        }
        session.state.value == ConnectionState.CONNECTED &&
            canonicalRegionIdentity(session.region.value) == expectedRegionId &&
            isLinksetConfirmedInScene(rootFirstIds)
    } ?: false
}

internal fun StudioPlanRezCoordinator.resolveLinksetRootId(
    prim: LocalScenePrim,
    primsByLocalId: Map<Long, LocalScenePrim>,
): Long = resolveProjectLinksetRootId(prim, primsByLocalId)

internal fun StudioPlanRezCoordinator.computeTargetPosition(anchor: Vec3, rootOrigin: Vec3, worldPosition: Vec3): Vec3 {
    val maxX = session.regionSizeX.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    val maxY = session.regionSizeY.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    return Vec3(
        x = (anchor.x + (worldPosition.x - rootOrigin.x)).coerceIn(0f, maxX),
        y = (anchor.y + (worldPosition.y - rootOrigin.y)).coerceIn(0f, maxY),
        z = (anchor.z + (worldPosition.z - rootOrigin.z)).coerceIn(0f, StudioPlanRezCoordinator.MAX_REGION_Z),
    )
}

internal fun StudioPlanRezCoordinator.resolveTexturePayload(
    texId: UUID,
    project: PrimforgeProject,
): StudioPlanLocalTexture? {
    val bundled = project.assets[texId]
    if (bundled != null && bundled.kind == PfsAssetKind.TEXTURE && bundled.bytes.isNotEmpty()) {
        return StudioPlanLocalTexture(
            localTextureId = texId,
            name = "Texture ${texId.toString().take(8)}",
            imageBytes = bundled.bytes,
        )
    }
    val entry = session.localTextures.get(texId) ?: return null
    if (entry.pngBytes.isEmpty()) return null
    return StudioPlanLocalTexture(
        localTextureId = texId,
        name = entry.displayName.ifBlank { "Studio Texture" },
        imageBytes = entry.pngBytes,
    )
}

internal fun resolveMaterialBytesForUpload(
    matId: UUID,
    project: PrimforgeProject,
    resolvedPbrMaterials: Map<UUID, GltfMaterial>,
    promotedTextureMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
): ByteArray? {
    val material = resolvedPbrMaterials[matId]
        ?: project.pbrMaterials[matId]
        ?: project.assets[matId]
            ?.takeIf { it.bytes.isNotEmpty() }
            ?.let { asset ->
                runCatching { GltfMaterial.parseGltf(String(asset.bytes, Charsets.UTF_8)) }.getOrNull()
            }
        ?: return null
    val rewrittenTextures = LinkedHashMap<TextureSlot, UUID>(material.textures.size)
    for ((slot, texId) in material.textures) {
        val resolved = resolveTextureUuidForWire(texId, promotedTextureMap, bundledTextureIds)
        if (resolved != Llsd.NIL_UUID) {
            rewrittenTextures[slot] = resolved
        }
    }
    val rewrittenSpec = material.specularTextureId
        ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
        ?.takeUnless { it == Llsd.NIL_UUID }
    val rewrittenSpecColor = material.specularColorTextureId
        ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
        ?.takeUnless { it == Llsd.NIL_UUID }
    val rewrittenTransmission = material.transmissionTextureId
        ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
        ?.takeUnless { it == Llsd.NIL_UUID }
    val rewrittenThickness = material.thicknessTextureId
        ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
        ?.takeUnless { it == Llsd.NIL_UUID }
    val cleanMaterial = material.copy(
        textures = rewrittenTextures,
        specularTextureId = rewrittenSpec,
        specularColorTextureId = rewrittenSpecColor,
        transmissionTextureId = rewrittenTransmission,
        thicknessTextureId = rewrittenThickness,
    )
    return cleanMaterial.toGltfJson().toByteArray(Charsets.UTF_8)
}

internal fun applyPromotedTextures(
    entry: TextureEntry,
    promotedMap: Map<UUID, UUID>,
): TextureEntry {
    if (promotedMap.isEmpty()) return entry
    val nextDefaultTex = promotedMap[entry.default.textureId] ?: entry.default.textureId
    val nextDefault = if (nextDefaultTex != entry.default.textureId) {
        entry.default.copy(textureId = nextDefaultTex)
    } else {
        entry.default
    }
    val nextFaces = HashMap<Int, FaceAppearance>(entry.explicitFaces.size)
    var changed = nextDefault !== entry.default
    for (faceIdx in entry.explicitFaces) {
        val face = entry.face(faceIdx)
        val promoted = promotedMap[face.textureId]
        if (promoted != null && promoted != face.textureId) {
            nextFaces[faceIdx] = face.copy(textureId = promoted)
            changed = true
        } else {
            nextFaces[faceIdx] = face
        }
    }
    return if (changed) TextureEntry(default = nextDefault, faces = nextFaces) else entry
}

internal fun resolveTextureUuidForWire(
    uuid: UUID,
    promotedMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
): UUID {
    promotedMap[uuid]?.let { promoted ->
        return promoted.takeUnless { LocalTextureRegistry.isLocalTextureId(it) } ?: Llsd.NIL_UUID
    }
    return if (LocalTextureRegistry.isLocalTextureId(uuid) || uuid in bundledTextureIds) {
        Llsd.NIL_UUID
    } else {
        uuid
    }
}

internal fun collectLegacyMaterialFacesToClear(
    liveObj: SimObject,
    liveTe: TextureEntry,
    desiredLegacyFaces: Set<Int>,
): List<Int> {
    val candidateFaces = if (liveTe.default.materialId != FaceAppearance.NULL_ID) {
        val faceCount = liveObj.resolvedFaceCount()
        val set = LinkedHashSet<Int>(faceCount + liveTe.explicitFaces.size)
        for (faceIdx in 0 until faceCount) {
            val _ = set.add(faceIdx)
        }
        for (faceIdx in liveTe.explicitFaces) {
            if (faceIdx >= 0) {
                val _ = set.add(faceIdx)
            }
        }
        set.sorted()
    } else {
        liveTe.explicitFaces.filter { it >= 0 }.sorted()
    }
    val toClear = ArrayList<Int>()
    for (faceIdx in candidateFaces) {
        if (faceIdx !in desiredLegacyFaces && liveTe.face(faceIdx).materialId != FaceAppearance.NULL_ID) {
            toClear += faceIdx
        }
    }
    return toClear
}

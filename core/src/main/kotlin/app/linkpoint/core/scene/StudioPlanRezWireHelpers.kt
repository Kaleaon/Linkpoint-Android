package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import java.util.UUID
import java.util.logging.Logger

private val wireSanitizeLogger: Logger = Logger.getLogger(StudioPlanRezCoordinator::class.java.name)

internal fun sanitizeGltfMaterialTexturesForWire(
    material: GltfMaterial,
    promotedTextureMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
): GltfMaterial {
    val rewrittenTextures = LinkedHashMap<TextureSlot, UUID>(material.textures.size)
    for ((slot, texId) in material.textures) {
        val resolved = resolveOptionalTextureUuidForWire(
            uuid = texId,
            promotedMap = promotedTextureMap,
            bundledTextureIds = bundledTextureIds,
            primName = primName,
            faceIdx = faceIdx,
            contextLabel = "PBR base $slot",
        )
        if (resolved != null) {
            rewrittenTextures[slot] = resolved
        }
    }
    val rewrittenSpec = material.specularTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base specular")
    }
    val rewrittenSpecColor = material.specularColorTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base specular color")
    }
    val rewrittenTransmission = material.transmissionTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base transmission")
    }
    val rewrittenThickness = material.thicknessTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base thickness")
    }
    return material.copy(
        textures = rewrittenTextures,
        specularTextureId = rewrittenSpec,
        specularColorTextureId = rewrittenSpecColor,
        transmissionTextureId = rewrittenTransmission,
        thicknessTextureId = rewrittenThickness,
    )
}

internal fun sanitizeMaterialOverrideForWire(
    override: MaterialOverride,
    promotedTextureMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
): MaterialOverride {
    if (override.textures.isEmpty()) return override
    val sanitizedTextures = override.textures.mapIndexed { slotIdx, texId ->
        texId?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR override slot $slotIdx")
        }
    }
    return override.copy(textures = sanitizedTextures)
}

internal fun sanitizeLegacyMaterialForWire(
    material: LegacyMaterial,
    promotedTextureMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
): LegacyMaterial {
    val resolvedNorm = material.normMap?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "legacy normal map")
    }
    val resolvedSpec = material.specMap?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "legacy specular map")
    }
    return material.copy(
        normMap = resolvedNorm,
        specMap = resolvedSpec,
    )
}

internal fun resolveOptionalTextureUuidForWire(
    uuid: UUID,
    promotedMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
    contextLabel: String,
): UUID? {
    if (uuid == Llsd.NIL_UUID) return null
    promotedMap[uuid]?.let { promoted ->
        return promoted.takeUnless { it == Llsd.NIL_UUID || LocalTextureRegistry.isLocalTextureId(it) }
    }
    if (LocalTextureRegistry.isLocalTextureId(uuid) || uuid in bundledTextureIds) {
        wireSanitizeLogger.warning(
            "Skipping unresolved local or unpromoted bundled texture UUID $uuid ($contextLabel) on prim '$primName' face $faceIdx",
        )
        return null
    }
    return uuid
}

internal fun buildWireOverrideGltfMaterial(
    base: GltfMaterial?,
    override: MaterialOverride,
): GltfMaterial = ResolvedPbr.resolve(base, override).toGltfMaterial()

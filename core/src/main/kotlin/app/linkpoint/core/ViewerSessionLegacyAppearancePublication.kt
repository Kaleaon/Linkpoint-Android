package app.linkpoint.core

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.VisualParams

/** Legacy appearance texture-entry assembly and packet publication, shared by the session handler. */
private fun ViewerSession.buildAppearanceTextureEntry(): TextureEntry {
    var te = scene.avatarAppearance(selfId)?.textures ?: TextureEntry(
        FaceAppearance(AvatarTextureSlots.IMG_DEFAULT_AVATAR, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
        emptyMap(),
    )
    for ((bakeIdx, cachedTexId) in lastBakedTextures) {
        val slot = AvatarTextureSlots.bakedIndexToSlot(bakeIdx) ?: continue
        if (cachedTexId == Messages.NULL_UUID ||
            AvatarTextureSlots.isUnsetTexture(cachedTexId) ||
            LocalTextureRegistry.isLocalTextureId(cachedTexId)
        ) {
            continue
        }
        val currentTexId = if (slot in te.explicitFaces) te.face(slot).textureId else null
        if (currentTexId != cachedTexId) {
            te = te.withFace(slot, FaceAppearance(cachedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f))
        }
    }
    return LocalTextureRegistry.sanitizeAvatarTextureEntry(te)
}

internal fun ViewerSession.sendLegacyAgentSetAppearance(visualParams: ByteArray?) {
    val c = circuit ?: return
    val appearance = scene.avatarAppearance(selfId)
    val existingParams = appearance?.persistedVisualParams
    val params = when {
        visualParams != null && visualParams.isNotEmpty() -> visualParams
        existingParams != null && existingParams.isNotEmpty() -> existingParams
        else -> VisualParams.defaultParams()
    }
    val size = selfAvatarBoundingSize(params)
    val existingTe = appearance?.textures
    val hasSyntheticExistingTe = existingTe != null && LocalTextureRegistry.containsSyntheticUuid(existingTe)
    val hasNewCachedBake = lastBakedTextures.any { (bakeIdx, cachedTexId) ->
        val slot = AvatarTextureSlots.bakedIndexToSlot(bakeIdx) ?: return@any false
        cachedTexId != Messages.NULL_UUID &&
            !AvatarTextureSlots.isUnsetTexture(cachedTexId) &&
            !LocalTextureRegistry.isLocalTextureId(cachedTexId) &&
            (existingTe == null || slot !in existingTe.explicitFaces || existingTe.face(slot).textureId != cachedTexId)
    }
    val teBytes = if (!hasSyntheticExistingTe && !hasNewCachedBake && appearance?.textureEntryBytes?.isNotEmpty() == true) {
        appearance.textureEntryBytes
    } else {
        buildAppearanceTextureEntry().serialize()
    }
    val wearableData = lastBakeCacheHashes.entries
        .sortedBy { it.key }
        .filterNot { (_, cacheId) -> LocalTextureRegistry.isLocalTextureId(cacheId) }
        .map { (bakedIndex, cacheId) -> bakedIndex to cacheId }
    val serial = appearanceSerial.getAndIncrement()
    c.send(
        Messages.agentSetAppearance(
            agentId = agentId,
            sessionId = sessionId,
            serialNum = serial,
            size = size,
            visualParams = params,
            textureEntry = teBytes,
            wearableData = wearableData,
            hoverZ = activeAvatarHoverZ(appearance),
        ),
    )
}

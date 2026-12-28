package app.linkpoint.viewer

import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.viewer.data.*
import java.util.UUID

/**
 * Extracts only the [ObjectPropertiesInfo] entries belonging to the local avatar's currently
 * attached body and HUD objects from [allProperties]. Used to scope UI observation and
 * complexity evaluation so unrelated region object metadata flushes do not trigger work.
 */
internal fun ViewerHost.filterLocalAttachmentObjectPropertiesImpl(
    allProperties: Map<UUID, ObjectPropertiesInfo> = session.objectProperties.value,
): Map<UUID, ObjectPropertiesInfo> {
    if (allProperties.isEmpty()) return emptyMap()
    val selfAvatar = session.selfId?.let { session.scene.findByFullId(it) } ?: return emptyMap()
    val bodyAttachments = session.scene.bodyAttachmentsOf(selfAvatar.localId)
    val hudAttachments = session.scene.wornHudCandidates(selfAvatar.localId)
    if (bodyAttachments.isEmpty() && hudAttachments.isEmpty()) return emptyMap()
    val filtered = LinkedHashMap<UUID, ObjectPropertiesInfo>(bodyAttachments.size + hudAttachments.size)
    for (obj in bodyAttachments) {
        val fullId = obj.fullId ?: continue
        allProperties[fullId]?.let { filtered[fullId] = it }
    }
    for (obj in hudAttachments) {
        val fullId = obj.fullId ?: continue
        allProperties[fullId]?.let { filtered[fullId] = it }
    }
    return filtered
}

/**
 * Resolves the local resident's [AvatarComplexityReport], preferring the live renderer report
 * when it matches the current scene's body attachments and falling back to evaluating
 * [AvatarComplexity.evaluate] directly against `session.scene` (using any cached decoded mesh
 * triangle counts from [meshes]) when no 3D renderer is actively publishing or when attachments
 * changed while the 3D view was paused.
 */
internal fun ViewerHost.resolveSelfAvatarComplexityImpl(
    rendererReport: AvatarComplexityReport? = _selfAvatarComplexity.value,
    localAttachmentProps: Map<UUID, ObjectPropertiesInfo>? = null,
): AvatarComplexityReport? {
    val selfId = session.selfId
    val selfAvatar = selfId?.let { session.scene.findByFullId(it) }
    if (selfAvatar == null) {
        return rendererReport
    }
    val bodyAttachments = session.scene.bodyAttachmentsOf(selfAvatar.localId)
    if (rendererReport != null &&
        rendererReport.localId == selfAvatar.localId &&
        rendererReport.attachmentCount == bodyAttachments.size
    ) {
        return rendererReport
    }
    val resolvedProps = localAttachmentProps ?: filterLocalAttachmentObjectProperties()
    return AvatarComplexity.evaluate(
        avatar = selfAvatar,
        bodyAttachments = bodyAttachments,
        triangleLookup = { obj ->
            val sculpt = obj.sculpt
            if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                meshes.peekTriangleCount(sculpt.assetId) ?: AvatarComplexity.defaultTriangleEstimate(obj)
            } else {
                AvatarComplexity.defaultTriangleEstimate(obj)
            }
        },
        maxComplexity = maxAvatarComplexity.value,
        isSelf = true,
        nameLookup = { obj ->
            obj.fullId?.let { resolvedProps[it]?.name }
                ?: session.objectPropertiesFor(obj.localId, obj.fullId)?.name
        },
    )
}

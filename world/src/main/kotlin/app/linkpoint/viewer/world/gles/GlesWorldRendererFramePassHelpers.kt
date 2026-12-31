package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.shared.RegionObjectKey

internal fun GlesWorldRenderer.collectOwnedRiggedAttachments(
    avatarLocalId: Long,
    outKeys: MutableCollection<RegionObjectKey>,
) {
    for (candidateId in dynamicDrawnIndex.animatedDrawnIds) {
        val candidate = drawn[candidateId] ?: continue
        if (candidate.isRiggedAttachment && candidate.ownerAvatarLocalId == avatarLocalId) {
            val _ = outKeys.add(RegionObjectKey(0L, candidateId))
        }
    }
}

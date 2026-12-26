package app.linkpoint.core

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.VisualParams
import java.util.UUID

internal fun ViewerSession.resolvePreviewAvatarBoundingSize(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 {
    if (visualParams != null && visualParams.isNotEmpty()) {
        return VisualParams.computeAvatarSize(visualParams)
    }
    val scale = selfId?.let { scene.findByFullId(it) }?.scale
    return if (
        scale != null &&
        scale.x.isFinite() && scale.x > 0.01f &&
        scale.y.isFinite() && scale.y > 0.01f &&
        scale.z.isFinite() && scale.z > 0.01f
    ) {
        scale
    } else {
        VisualParams.DEFAULT_AVATAR_SIZE
    }
}

internal fun ViewerSession.resolvePreviewVisualParams(
    avatarId: UUID,
    incoming: ByteArray,
): ByteArray {
    val dirtyState = currentAppearanceDirtyState()
    return when {
        dirtyState.allSlotsLegacy -> {
            val local = scene.avatarAppearance(avatarId)?.visualParams
            if (local != null && local.isNotEmpty()) ByteArray(0) else incoming
        }

        dirtyState.slots.isNotEmpty() -> mergeIncomingVisualParamsForDirtySlots(
            incoming = incoming,
            local = scene.avatarAppearance(avatarId)?.visualParams,
            dirtySlots = dirtyState.slots,
        )

        else -> incoming
    }
}

private fun mergeIncomingVisualParamsForDirtySlots(
    incoming: ByteArray,
    local: ByteArray?,
    dirtySlots: Set<WearableType>,
): ByteArray {
    if (incoming.isEmpty() || local == null || local.isEmpty() || dirtySlots.isEmpty()) {
        return incoming
    }
    val merged = if (incoming.size >= local.size) {
        incoming.copyOf()
    } else {
        local.copyOf().also { incoming.copyInto(it) }
    }
    for (slot in dirtySlots) {
        for (idx in VisualParams.wireIndicesFor(slot)) {
            if (idx in merged.indices && idx in local.indices) {
                merged[idx] = local[idx]
            }
        }
    }
    return merged
}

package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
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

/**
 * Execute an offscreen mirrored reflection pass (`GL_CW` winding due to negative-determinant
 * reflection transforms) while unconditionally restoring `GL_CCW` winding,
 * `offscreenReflectionPassActive = false`, and framebuffer/viewport/clear-color state even if a
 * draw call throws.
 */
internal inline fun runWithMirroredWindingGuard(
    setFrontFace: (Int) -> Unit,
    setOffscreenReflectionPassActive: (Boolean) -> Unit,
    onCompleted: () -> Unit,
    onAborted: () -> Unit,
    onFinallyRestore: () -> Unit = {},
    block: () -> Unit,
) {
    var completed = false
    setFrontFace(GLES20.GL_CW)
    try {
        block()
        completed = true
    } finally {
        setOffscreenReflectionPassActive(false)
        setFrontFace(GLES20.GL_CCW)
        try {
            if (completed) {
                onCompleted()
            } else {
                onAborted()
            }
        } finally {
            onFinallyRestore()
        }
    }
}

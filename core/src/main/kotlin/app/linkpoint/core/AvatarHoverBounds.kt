package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.MAX_HOVER_HEIGHT
import app.linkpoint.core.ViewerSession.Companion.MIN_HOVER_HEIGHT
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams

/**
 * Pure avatar geometry helpers extracted from [ViewerSessionShapeAppearanceHandler]:
 * hover-height clamping and self bounding-size resolution. Behaviour is unchanged;
 * the handler still owns session state (local override, scene lookup) and delegates
 * the arithmetic/selection here so it can be unit-tested without a session.
 */

/** Clamp a raw hover height to the supported range; non-finite input reads as no hover. */
internal fun clampAvatarHoverZ(raw: Float): Float =
    if (raw.isFinite()) raw.coerceIn(MIN_HOVER_HEIGHT, MAX_HOVER_HEIGHT) else 0f

/**
 * Resolve the self avatar's bounding size: computed from [visualParams] when present,
 * otherwise the scene object's [scale] when every component is finite and positive,
 * otherwise the default avatar size. [scale] is only consulted when [visualParams]
 * is null or empty, matching the handler's previous short-circuit.
 */
internal fun resolveAvatarBoundingSize(
    visualParams: ByteArray?,
    scale: () -> Vec3?,
): Vec3 {
    if (visualParams != null && visualParams.isNotEmpty()) {
        return VisualParams.computeAvatarSize(visualParams)
    }
    val sceneScale = scale()
    return if (
        sceneScale != null &&
        sceneScale.x.isFinite() && sceneScale.x > 0.01f &&
        sceneScale.y.isFinite() && sceneScale.y > 0.01f &&
        sceneScale.z.isFinite() && sceneScale.z > 0.01f
    ) {
        sceneScale
    } else {
        VisualParams.DEFAULT_AVATAR_SIZE
    }
}

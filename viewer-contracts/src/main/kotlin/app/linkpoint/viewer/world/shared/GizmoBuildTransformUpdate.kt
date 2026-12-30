package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3

/** Single object transform update emitted during or at the end of a Build Studio gizmo drag. */
data class GizmoBuildTransformUpdate(
    val localId: Long,
    val position: Vec3? = null,
    val rotation: Quat? = null,
    val scale: Vec3? = null,
)

package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Builds a [CameraFocusTarget] for a resident by resolving region-space world coordinates via
 * [SceneStore.interpolatedWorldTransform] (composing any linkset/seat parent transforms) before
 * falling back to coarse region coordinates ([fallbackX], [fallbackY], [fallbackZ]).
 */
internal fun buildResidentCameraFocusTarget(
    scene: SceneStore,
    residentId: UUID,
    fallbackX: Float,
    fallbackY: Float,
    fallbackZ: Float,
    displayName: String?,
): CameraFocusTarget {
    val sceneObj = scene.findByFullId(residentId)
    val fallbackPos = sceneObj?.let { scene.interpolatedWorldTransform(it)?.first }
        ?: Vec3(fallbackX, fallbackY, fallbackZ)
    return CameraFocusTarget(
        fallbackPosition = fallbackPos,
        localId = sceneObj?.localId,
        fullId = residentId,
        displayName = displayName?.takeIf { it.isNotBlank() },
    )
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/**
 * Push live shape slider preview params (including Hover `id=11001` via `visualParams[IDX_HOVER]`)
 * to [app.linkpoint.core.scene.SceneStore] so all three shape editors update the live 3D avatar
 * consistently while keeping `SceneStore.hoverHeight` as pure Grid Hover Offset (`AgentPreferences`).
 */
fun applyShapePreviewToScene(
    host: ViewerHost,
    selfId: UUID?,
    nextParams: ByteArray,
    editedSpec: ShapeSliderSpec? = null,
    authoritative: Boolean = false,
) {
    applyShapePreviewToSceneStore(
        scene = host.session.scene,
        selfId = selfId,
        nextParams = nextParams,
        activeGridHoverZ = host.localHoverHeight.value,
        editedSpec = editedSpec,
        authoritative = authoritative,
    )
}

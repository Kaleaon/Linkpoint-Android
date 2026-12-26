package app.linkpoint.viewer.world

import android.os.Looper
import app.linkpoint.core.scene.PickHit

internal fun WorldRenderer.isViewportHoverSuppressed(): Boolean = viewportTouchSuppressed || viewportHoverSuppressed

internal fun WorldRenderer.applyViewportTouchSuppressed(suppressed: Boolean) {
    viewportTouchSuppressed = suppressed
    if (suppressed) {
        clearViewportHover()
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
        activeTouchController?.setTouchInputSuppressed(suppressed)
    } else {
        val _ = mainHandler.post { activeTouchController?.setTouchInputSuppressed(viewportTouchSuppressed) }
    }
}

internal fun WorldRenderer.applyViewportHoverSuppressed(suppressed: Boolean) {
    viewportHoverSuppressed = suppressed
    if (suppressed) {
        clearViewportHover()
    }
}

internal fun WorldRenderer.dispatchViewportHoverInternal(
    sv: WorldSurfaceView,
    hoverX: Float,
    hoverY: Float,
    viewWidth: Int,
    viewHeight: Int,
) {
    if (isViewportHoverSuppressed()) {
        clearViewportHoverInternal()
        return
    }
    viewportPicker.dispatchViewportHover(
        hoverX = hoverX,
        hoverY = hoverY,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
        resolveHudLabel = { localId, hudRootId -> resolveHoverHudLabelInternal(localId, hudRootId) },
        resolveWorldLabel = { hit -> resolveHoverWorldLabelInternal(hit) },
        postToMainThread = { action -> sv.post(action) },
        onHoverTarget = { target ->
            if (isViewportHoverSuppressed()) {
                _hoveredWorldTarget.value = null
                if (attachedSurface === sv) {
                    sv.clearMouseHoverState(notifyExit = false)
                }
                return@dispatchViewportHover
            }
            _hoveredWorldTarget.value = target
            if (attachedSurface === sv) {
                sv.applyHoverPointerIcon(target?.isInteractive == true)
            }
        },
        isHoverSuppressed = { isViewportHoverSuppressed() },
    )
}

internal fun WorldRenderer.clearViewportHoverInternal() {
    viewportPicker.clearHover()
    _hoveredWorldTarget.value = null
    if (Looper.myLooper() == Looper.getMainLooper()) {
        attachedSurface?.clearMouseHoverState(notifyExit = false)
    } else {
        val _ = mainHandler.post {
            attachedSurface?.clearMouseHoverState(notifyExit = false)
        }
    }
}

private fun WorldRenderer.resolveHoverHudLabelInternal(localId: Long, hudRootId: Long): String {
    val prim = session.scene.get(localId)
    val root = session.scene.get(hudRootId)
    val primProps = session.objectPropertiesFor(localId, prim?.fullId)
    val rootProps = session.objectPropertiesFor(hudRootId, root?.fullId)
    return primProps?.name?.takeIf { it.isNotBlank() }
        ?: prim?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
        ?: rootProps?.name?.takeIf { it.isNotBlank() }
        ?: root?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
        ?: "HUD #$localId"
}

private fun WorldRenderer.resolveHoverWorldLabelInternal(hit: PickHit): String {
    val targetId = hit.fullId ?: hit.obj.fullId
    return if (hit.isAvatar) {
        targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: "Resident"
    } else {
        val props = session.objectPropertiesFor(hit.obj.localId, targetId)
        props?.name?.takeIf { it.isNotBlank() }
            ?: targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: "Object #${hit.obj.localId}"
    }
}

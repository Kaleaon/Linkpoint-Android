package app.linkpoint.viewer.world

internal fun WorldRenderer.isFilamentCameraPassthroughActiveForTouch(): Boolean = cinematicLook.studioBackdrop.isTransparentPassthrough && postProcessingSupported

internal fun WorldRenderer.handleFilamentPassthroughDrag(
    panDx: Float,
    panDy: Float,
    viewHeight: Int,
) {
    val yawDeltaRad = -panDx * 0.006f
    if (arCoreSessionActive) {
        arCoreEglBridge?.adjustAnchorYaw(yawDeltaRad)
    } else {
        val verticalScale = (cameraRig.distance * 0.55f / viewHeight.coerceAtLeast(1)).coerceIn(0.0008f, 0.01f)
        val verticalDeltaMeters = panDy * verticalScale
        cameraRig.adjustPassthroughFraming(
            deltaYawRad = yawDeltaRad,
            deltaVerticalMeters = verticalDeltaMeters,
        )
    }
}

internal fun WorldRenderer.handleFilamentPassthroughPinch(pinchRatio: Float) {
    if (arCoreSessionActive) {
        arCoreEglBridge?.scaleAnchor(pinchRatio)
    } else {
        cameraRig.scalePassthroughSubject(pinchRatio)
    }
}

internal fun WorldRenderer.handleFilamentPassthroughRecenterTap() {
    cameraRig.recenterPassthroughFraming()
    onCameraPassthroughRecenter?.invoke()
}

internal fun WorldRenderer.handleFilamentPassthroughTap(x: Float, y: Float) {
    if (arCoreSessionActive) {
        pendingArCoreTapX = x
        pendingArCoreTapY = y
    } else {
        handleFilamentPassthroughRecenterTap()
    }
}

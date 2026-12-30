package app.linkpoint.viewer.world

import android.view.View
import android.view.ViewConfiguration

internal fun isHudEditAllowedForTouch(
    isMeasureMode: Boolean,
    isHudEditActive: () -> Boolean,
): Boolean = !isMeasureMode && isHudEditActive()

internal fun dispatchGuardedHudGrabDown(
    isMeasureMode: Boolean,
    view: View,
    x: Float,
    y: Float,
    onHudGrabDown: (View, Float, Float) -> Boolean,
): Boolean = !isMeasureMode && onHudGrabDown(view, x, y)

internal fun WorldRenderer.createTouchController(): ViewportTouchController {
    val viewConfig = ViewConfiguration.get(context)
    val touchSlop = viewConfig.scaledTouchSlop.toFloat().coerceAtLeast(16f)
    val doubleTapSlop = viewConfig.scaledDoubleTapSlop.toFloat().coerceAtLeast(touchSlop * 2f)
    return ViewportTouchController(
        cameraRig = cameraRig,
        touchSlopPx = touchSlop,
        tapMaxDurationMs = WorldRenderer.TAP_MAX_MS,
        doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout().toLong().coerceAtLeast(150L),
        doubleTapSlopPx = doubleTapSlop,
        isHudEditActive = { isHudEditAllowedForTouch(gizmoController.isMeasureMode, hudControls::isHudEditActive) },
        onHudPinch = hudControls::onHudPinch,
        onHudPan = hudControls::onHudPan,
        onHudGrabDown = { view, x, y ->
            dispatchGuardedHudGrabDown(gizmoController.isMeasureMode, view, x, y, hudControls::onHudGrabDown)
        },
        onHudGrabMove = hudControls::onHudGrabMove,
        onHudGrabUp = hudControls::onHudGrabUp,
        onHudGrabCancel = hudControls::onHudGrabCancel,
        onGizmoGrabDown = { _, x, y, toolType -> gizmoController.onGizmoGrabDown(x, y, toolType) },
        onGizmoGrabMove = { _, x, y -> gizmoController.onGizmoGrabMove(x, y) },
        onGizmoGrabUp = { _, x, y -> gizmoController.onGizmoGrabUp(x, y) },
        onGizmoGrabCancel = gizmoController::onGizmoGrabCancel,
        onGizmoPressureUpdate = gizmoController::updatePointerPressure,
        canHandoffGizmoToTwoFingerCamera = { gizmoController.isTerrainSculptActive },
        onWorldGrabHold = { view, x, y -> !gizmoController.isMeasureMode && worldTouchGrab.onWorldGrabHold(view, x, y) },
        onWorldGrabMove = worldTouchGrab::onWorldGrabMove,
        onWorldGrabUp = worldTouchGrab::onWorldGrabUp,
        onWorldGrabCancel = worldTouchGrab::onWorldGrabCancel,
        isHapticsEnabled = { hapticsEnabled },
        isDoubleTapEnabled = { doubleTapLandEnabled && !diagnosticPickMode && !gizmoController.isMeasureMode },
        onFallbackTap = { view, x, y -> val _ = dispatchViewportTap(view, x, y) },
        onFallbackDoubleTap = { view, x, y -> val _ = dispatchViewportDoubleTap(view, x, y) },
        onStylusPrimaryButton = { view, x, y ->
            viewportPicker.dispatchStylusContextPick(view, x, y) { hit ->
                (onStylusContextMenu ?: onWorldPick)?.invoke(hit)
            }
        },
        onSecondaryClick = { view, x, y ->
            val _ = viewportPicker.dispatchSecondaryPick(view, x, y)
        },
        onAltPrimaryFocusDown = { view, x, y ->
            viewportPicker.dispatchAltFocusPick(view, x, y)
        },
        isCameraPassthroughActive = {
            cinematicLook.studioBackdrop.isTransparentPassthrough && postProcessingSupported
        },
        onPassthroughDrag = { panDx, panDy, viewHeight ->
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
        },
        onPassthroughPinch = { pinchRatio ->
            if (arCoreSessionActive) {
                arCoreEglBridge?.scaleAnchor(pinchRatio)
            } else {
                cameraRig.scalePassthroughSubject(pinchRatio)
            }
        },
        onPassthroughRecenterTap = {
            cameraRig.recenterPassthroughFraming()
            onCameraPassthroughRecenter?.invoke()
        },
        onPassthroughTap = { x, y ->
            if (arCoreSessionActive) {
                pendingArCoreTapX = x
                pendingArCoreTapY = y
            } else {
                cameraRig.recenterPassthroughFraming()
                onCameraPassthroughRecenter?.invoke()
            }
        },
        isHudLoupeModeEnabled = { hudLoupeModeEnabled && !gizmoController.isMeasureMode },
        canStartHudLoupeAt = { view, x, y ->
            onHudLoupeStart != null && hudControls.canStartHudLoupeAt(view, x, y)
        },
        onHudLoupeStart = { _, x, y -> onHudLoupeStart?.invoke(x, y) == true },
        onHudLoupeMove = { _, x, y -> onHudLoupeMove?.invoke(x, y) },
        onHudLoupeCommit = { _, x, y -> onHudLoupeCommit?.invoke(x, y) },
        onHudLoupeCancel = { onHudLoupeCancel?.invoke() },
        isBoxSelectModeEnabled = { boxSelectModeEnabled },
        onMarqueeStart = { _, x, y ->
            activeMarqueeStartX = x
            activeMarqueeStartY = y
            onMarqueeRectChanged?.invoke(
                app.linkpoint.viewer.world.shared.MarqueeSelectionRect(x, y, x, y),
            )
        },
        onMarqueeMove = { _, x, y ->
            onMarqueeRectChanged?.invoke(
                app.linkpoint.viewer.world.shared.MarqueeSelectionRect(
                    activeMarqueeStartX,
                    activeMarqueeStartY,
                    x,
                    y,
                ),
            )
        },
        onMarqueeCommit = { view, startX, startY, endX, endY ->
            onMarqueeRectChanged?.invoke(null)
            val _ = viewportPicker.dispatchMarqueeSelect(view, startX, startY, endX, endY) { ids ->
                onMarqueeSelectionResult?.invoke(ids)
            }
        },
        onMarqueeCancel = {
            onMarqueeRectChanged?.invoke(null)
        },
    )
}

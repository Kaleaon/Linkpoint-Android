package app.linkpoint.viewer.world

import android.view.ViewConfiguration
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.SharedInWorldTouchGrabCoordinator
import app.linkpoint.viewer.world.shared.SharedViewportPickCoordinator

internal fun WorldRenderer.createHudControls(): SharedHudControlCoordinator = SharedHudControlCoordinator(
    session = session,
    multiHudState = multiHudState,
    isDestroyed = { destroyed },
    isStereoPreviewEnabled = { isEffectiveStereoPreviewActive() },
    isDiagnosticPickMode = { diagnosticPickMode },
    isHapticsEnabled = { hapticsEnabled },
    surfaceProvider = { attachedSurface },
    pickAt = hudRenderer::pickAt,
    pickHud = hudRenderer::pickHud,
    onTap = hudRenderer::onTap,
    activateVirtualPrim = hudRenderer::activateVirtualPrim,
    onHudMediaPickProvider = { onHudMediaPick },
    onHudClickActionProvider = { onHudClickAction },
    mediaEnabledProvider = { sharedMediaEnabled },
    cameraModeProvider = { cameraRig.mode },
    showHudsInMouselookProvider = { showHudsInMouselook },
    onHudStateMutated = onHudStateMutated,
)

internal fun WorldRenderer.createViewportPicker(): SharedViewportPickCoordinator = SharedViewportPickCoordinator(
    threadName = "linkpoint-world-picker",
    session = session,
    cameraRig = cameraRig,
    hudControls = hudControls,
    pickingSupport = pickingSupport,
    isDestroyed = { destroyed },
    isStereoPreviewEnabled = { isEffectiveStereoPreviewActive() },
    isStereoHeadTrackingPaused = { stereoHeadTrackingPaused },
    lastStereoEyesProvider = { lastStereoEyes },
    lastCameraPoseProvider = { lastCameraPose },
    targetProvider = { Vec3(targetX, targetY, targetZ) },
    fovDegreesProvider = { fovDegrees },
    isDiagnosticPickMode = { diagnosticPickMode },
    setDiagnosticPickMode = { diagnosticPickMode = it },
    ownLocalIdProvider = { ownLocalId },
    assetBlacklistProvider = { assetBlacklist },
    buildDiagnosticRayTargets = { pose, fov -> buildDiagnosticRayTargetsOnMainThread(pose, fov) },
    onWorldPickProvider = { onWorldPick },
    onWorldSecondaryPickProvider = { onWorldSecondaryPick },
    onDiagnosticPickProvider = { onDiagnosticPick },
    onWorldDoubleTapProvider = { onWorldDoubleTap },
    onWorldTerrainTapProvider = { onWorldTerrainTap },
    mouselookSelfVisibilityProvider = { renderDebugFilter.mouselookSelfVisibility },
    mouselookSelfVisibilitySnapshotProvider = { mouselookSelfVisibilitySnapshot },
    isHeadRiggedMesh = meshes::peekIsHeadRigged,
    buildPickCandidateFilterProvider = { buildPickCandidateFilter },
    onBuildPickFilteredOutProvider = { onBuildPickFilteredOut },
    sharedMediaEnabledProvider = { sharedMediaEnabled },
    isBuildModeSelectionActive = { buildModeSelectionActive },
)

internal fun WorldRenderer.createWorldTouchGrab(): SharedInWorldTouchGrabCoordinator = SharedInWorldTouchGrabCoordinator(
    session = session,
    viewportPicker = viewportPicker,
    isDestroyed = { destroyed },
    isDiagnosticPickMode = { diagnosticPickMode },
    isHapticsEnabled = { hapticsEnabled },
)

internal fun WorldRenderer.pickHudLabelAtScreenImpl(xPx: Float, yPx: Float): String? {
    val w = viewportWidth
    val h = viewportHeight
    if (w <= 0 || h <= 0) return null
    val hudHit = hudRenderer.pickAt(xPx, yPx, w, h) ?: return null
    val obj = session.scene.get(hudHit.pick.localId)
    val props = session.objectPropertiesFor(hudHit.pick.localId, obj?.fullId)
    return props?.name?.takeIf { it.isNotBlank() }
        ?: obj?.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        ?: hudHit.point.name
}

internal fun WorldRenderer.requestStylusContextPickImpl(xPx: Float, yPx: Float): Boolean {
    val sv = attachedSurface ?: return false
    return viewportPicker.dispatchStylusContextPick(sv, xPx, yPx) { hit ->
        (onStylusContextMenu ?: onWorldPick)?.invoke(hit)
    }
}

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
        isHudEditActive = hudControls::isHudEditActive,
        onHudPinch = hudControls::onHudPinch,
        onHudPan = hudControls::onHudPan,
        onHudGrabDown = hudControls::onHudGrabDown,
        onHudGrabMove = hudControls::onHudGrabMove,
        onHudGrabUp = hudControls::onHudGrabUp,
        onHudGrabCancel = hudControls::onHudGrabCancel,
        onGizmoGrabDown = { _, x, y, toolType -> gizmoController.onGizmoGrabDown(x, y, toolType) },
        onGizmoGrabMove = { _, x, y -> gizmoController.onGizmoGrabMove(x, y) },
        onGizmoGrabUp = { _, x, y -> gizmoController.onGizmoGrabUp(x, y) },
        onGizmoGrabCancel = gizmoController::onGizmoGrabCancel,
        onGizmoPressureUpdate = gizmoController::updatePointerPressure,
        canHandoffGizmoToTwoFingerCamera = { gizmoController.isTerrainSculptActive },
        onWorldGrabHold = worldTouchGrab::onWorldGrabHold,
        onWorldGrabMove = worldTouchGrab::onWorldGrabMove,
        onWorldGrabUp = worldTouchGrab::onWorldGrabUp,
        onWorldGrabCancel = worldTouchGrab::onWorldGrabCancel,
        isHapticsEnabled = { hapticsEnabled },
        isDoubleTapEnabled = { doubleTapLandEnabled && !diagnosticPickMode },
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
        isHudLoupeModeEnabled = { hudLoupeModeEnabled },
        canStartHudLoupeAt = { view, x, y ->
            onHudLoupeStart != null && hudControls.canStartHudLoupeAt(view, x, y)
        },
        onHudLoupeStart = { _, x, y -> onHudLoupeStart?.invoke(x, y) == true },
        onHudLoupeMove = { _, x, y -> onHudLoupeMove?.invoke(x, y) },
        onHudLoupeCommit = { _, x, y -> onHudLoupeCommit?.invoke(x, y) },
        onHudLoupeCancel = { onHudLoupeCancel?.invoke() },
    )
}

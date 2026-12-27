package app.linkpoint.viewer.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.key
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.PointerCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
internal fun WorldScreenState.WorldEngineLifecycleEffects() {
    DisposableEffect(host.worldInput) {
        val listener: (Boolean) -> Unit = { hasCapture ->
            handlePointerCaptureChanged(hasCapture)
        }
        host.worldInput.onPointerCaptureChangedListener = listener
        onDispose {
            if (host.worldInput.onPointerCaptureChangedListener === listener) {
                host.worldInput.onPointerCaptureChangedListener = null
            }
        }
    }
    LaunchedEffect(isActive, worldInputOverlaySuppressed) {
        host.worldInput.overlayOpen = if (isActive) worldInputOverlaySuppressed else false
    }
    LaunchedEffect(
        surfaceViewRef,
        camMode,
        isActive,
        windowHasFocus,
        anyOverlayOpen,
        dockedPanelOpen,
        textInputFocused,
        imeVisible,
        isInPip,
        theaterCockpitActive,
        desktopFloaterOpen,
    ) {
        val shouldCapture = PointerCapturePolicy.shouldCapture(
            isMouselook = camMode == CameraMode.MOUSELOOK,
            worldActive = isActive,
            windowHasFocus = windowHasFocus,
            overlayOpen = anyOverlayOpen,
            textInputFocused = textInputFocused || imeVisible,
            isInPip = isInPip,
            dockedPanelOpen = dockedPanelOpen,
            theaterCockpitActive = theaterCockpitActive,
            desktopFloaterOpen = desktopFloaterOpen,
        )
        pointerCaptureTracker.onPolicyUpdated(shouldCapture)
        mouselookRecapturePromptVisible = pointerCaptureTracker.shouldShowRecaptureHint(
            shouldCapture = shouldCapture,
            pointerCaptured = host.worldInput.pointerCaptured.value,
            isMouselookForced = renderer.cameraRig.isMouselookForced(),
        )
        surfaceViewRef?.syncPointerCapture(shouldCapture)
    }
    LaunchedEffect(theaterCockpitActive) {
        if (!theaterCockpitActive) {
            theaterCockpitTab = TouchCockpitTab.TRACKPAD
        }
    }
    LaunchedEffect(isActive, anyOverlayOpen, desktopFloaterFocused, surfaceViewRef, hudTouchRestoreNonce) {
        if (!desktopFloaterFocused && shouldRestoreViewportFocusAfterOverlayClose(
                isActive = isActive,
                isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                anyOverlayOpen = anyOverlayOpen,
                textInputFocused = host.worldInput.textInputFocused,
            )
        ) {
            requestViewportFocus(clearComposeFocus = true)
        }
    }
    LaunchedEffect(isActive, imeVisible) {
        if (wasImeVisible && !imeVisible && isActive && !anyOverlayOpen && !desktopFloaterFocused) {
            requestViewportFocus(clearComposeFocus = true)
        }
        wasImeVisible = imeVisible
    }
    LaunchedEffect(isActive, viewportHoldsFocus) {
        host.worldInput.viewportFocused = isActive && viewportHoldsFocus
    }
    LaunchedEffect(viewportFocusReturnNonce) {
        if (viewportFocusReturnNonce > 0 && isActive && !anyOverlayOpen && !desktopFloaterFocused && !host.worldInput.textInputFocused && !imeVisible) {
            requestViewportFocus(clearComposeFocus = true)
        }
    }
    LaunchedEffect(isActive) {
        if (!isActive) {
            composeHudFocused = false
        }
    }

    AccessibleAutoDismissEffect(
        key = quickTouchBanner,
        baseTimeoutMs = 3_200L,
        containsText = true,
        containsControls = true,
        onDismiss = { quickTouchBanner = null },
    )
    DisposableEffect(renderer, host) {
        host.registerActiveRenderEngine(renderer)
        host.activeWorldCaptureHook = { includeScene, includeSnapshot, resolveMissingNames ->
            executeActiveWorldCapture(
                includeScene = includeScene,
                includeSnapshot = includeSnapshot,
                resolveMissingNames = resolveMissingNames,
                captureDiagnostics = {
                    renderer.captureSceneDiagnostics(
                        includeMeshIntegrityCheck = true,
                        includeAllRegionObjects = true,
                    )
                },
                resolveObjectNames = { missing ->
                    host.resolveNamesForObjects(missing, maxRequests = 500, timeoutMs = 1500L)
                },
                avatarComplexitySummary = host::avatarComplexitySummarySnapshot,
                captureViewportSnapshot = {
                    if (latestIsActive) {
                        surfaceViewRef?.takeIf { it.isShown }?.let { SnapshotCapture.captureBugReportSnapshot(it) }
                    } else {
                        null
                    }
                },
            )
        }
        onDispose {
            host.unregisterActiveRenderEngine(renderer)
            host.activeWorldCaptureHook = null
        }
    }

    // Back button closes diagnostic pick mode, 2D HUD layout edit mode, 3D HUD Adjust mode, snapshot preview, HUD menu, Cam sheet, shared media sheet, buy sheet, pick sheet, active bottom sheet, camera passthrough, or expanded chat mini-feed first, then resets a decoupled camera, then releases 3D viewport focus to the HUD in non-touch mode.
    val releaseViewportFocusOnBack = shouldReleaseViewportFocusOnBack(
        isActive = isActive,
        isInPip = isInPip,
        isTouchMode = inputModeManager.inputMode == InputMode.Touch,
        theaterCockpitActive = theaterCockpitActive,
        viewportHoldsFocus = viewportHoldsFocus,
        composeHudFocused = composeHudFocused,
        anyOverlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused,
        imeVisible = imeVisible,
    )
    PredictiveBackHandler(enabled = isActive && (diagnosticPickMode || hud2dEditLayoutMode || hudEditLayoutMode || showSnapshotPreview || hudMenuOpen || camControlsExpanded || arSpatialInspectorSubject != null || editorSpatialPinDraft != null || inspectedSpatialPinId != null || visualLensTarget != null || inspectAvatarAttachmentsTarget != null || sharedMediaTarget != null || quickBuyTarget != null || selectedPick != null || activeTool != ActiveWorldTool.NONE || cameraPassthroughState.active || chatMiniFeedExpanded || isCameraDecoupled || releaseViewportFocusOnBack)) { progressFlow ->
        try {
            progressFlow.collect { event ->
                worldBackPreviewState.onEvent(
                    event = event,
                    reducedMotion = worldReducedMotion,
                )
            }
            when {
                diagnosticPickMode -> diagnosticPickMode = false

                hud2dEditLayoutMode -> exitHud2dEditLayoutMode()

                hudEditLayoutMode -> hudEditLayoutMode = false

                showSnapshotPreview -> clearSnapshotPreview()

                hudMenuOpen -> hudMenuOpen = false

                camControlsExpanded -> camControlsExpanded = false

                arSpatialInspectorSubject != null -> arSpatialInspectorSubject = null

                editorSpatialPinDraft != null -> editorSpatialPinDraft = null

                inspectedSpatialPinId != null -> inspectedSpatialPinId = null

                visualLensTarget != null -> visualLensTarget = null

                inspectAvatarAttachmentsTarget != null -> inspectAvatarAttachmentsTarget = null

                sharedMediaTarget != null -> {
                    sharedMediaTarget = null
                    host.session.clearObjectMediaFocus()
                }

                quickBuyTarget != null -> quickBuyTarget = null

                selectedPick != null -> selectedPick = null

                activeTool != ActiveWorldTool.NONE -> {
                    if (canDismissActiveDockedTool()) {
                        activeTool = ActiveWorldTool.NONE
                    }
                }

                cameraPassthroughState.active -> exitCameraPassthrough()

                chatMiniFeedExpanded -> chatMiniFeedExpanded = false

                isCameraDecoupled -> {
                    renderer.cameraRig.resetToDefault(host.session.bodyYawRadians)
                }

                else -> {
                    releaseViewportFocusToHud()
                }
            }
            worldBackPreviewState.onCompleted()
        } catch (e: CancellationException) {
            worldBackPreviewState.onCancelled(reducedMotion = worldReducedMotion)
            throw e
        }
    }
    GyroViewfinderLifecycleEffect(
        gyroViewfinder = gyroViewfinder,
        cameraRig = renderer.cameraRig,
        isWorldResumed = isWorldResumed,
        activeTool = activeTool,
        gyroViewfinderState = gyroViewfinderState,
        cameraPassthroughActive = cameraPassthroughState.isCameraXActive,
    )
    DisposableEffect(gyroController, renderer, owner, shouldTrackHandheldGyro) {
        gyroController.onGyroDelta = { deltaYaw, deltaPitch ->
            renderer.cameraRig.applyGyroDelta(deltaYaw, deltaPitch)
        }
        gyroController.onRecenter = {
            renderer.cameraRig.recenterGyro(host.session.bodyYawRadians)
        }
        fun syncGyroTracking(resumed: Boolean) {
            if (shouldTrackHandheldGyro && resumed) {
                gyroController.startTracking()
            } else {
                gyroController.stopTracking()
            }
        }
        syncGyroTracking(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> syncGyroTracking(true)
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> gyroController.stopTracking()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            gyroController.stopTracking()
            gyroController.onGyroDelta = null
            gyroController.onRecenter = null
        }
    }
    LaunchedEffect(isInPip, syncWorldRenderState) {
        val currentState = owner.lifecycle.currentState
        syncWorldRenderState(
            currentState.isAtLeast(Lifecycle.State.RESUMED),
            currentState.isAtLeast(Lifecycle.State.STARTED),
            isInPip,
        )
    }
    DisposableEffect(owner, isActive, renderer, keepWorldInBackground, batterySaver) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> syncWorldRenderState(false, true, latestIsInPip)

                Lifecycle.Event.ON_RESUME -> syncWorldRenderState(true, true, latestIsInPip)

                Lifecycle.Event.ON_PAUSE -> syncWorldRenderState(
                    false,
                    owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
                    latestIsInPip,
                )

                Lifecycle.Event.ON_STOP -> syncWorldRenderState(false, false, latestIsInPip)

                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        val currentState = owner.lifecycle.currentState
        syncWorldRenderState(
            currentState.isAtLeast(Lifecycle.State.RESUMED),
            currentState.isAtLeast(Lifecycle.State.STARTED),
            latestIsInPip,
        )
        onDispose {
            owner.lifecycle.removeObserver(obs)
            host.worldInput.worldActive = false
            haltWorldInputs()
            renderer.stop()
        }
    }

    // Destroy Filament engine & GPU caches only when WorldScreen truly leaves composition (logout / option off).
    DisposableEffect(renderer) {
        onDispose {
            host.worldInput.worldActive = false
            host.worldInput.overlayOpen = false
            host.worldInput.viewportFocused = true
            haltWorldInputs()
            renderer.diagnosticPickMode = false
            renderer.onDiagnosticPick = null
            renderer.onWorldPick = null
            renderer.onWorldTerrainTap = null
            renderer.onStylusContextMenu = null
            renderer.onWorldDoubleTap = null
            renderer.doubleTapLandEnabled = false
            renderer.onWorldSecondaryPick = null
            renderer.onHudMediaPick = null
            renderer.onHudClickAction = null
            dragAndStylusState.clearAllJobs()
            renderer.destroy()
            if (engineHolder[0] === renderer) {
                engineHolder[0] = null
            }
            if (composedRendererHolder[0] === renderer) {
                composedRendererHolder[0] = null
            }
        }
    }
    LaunchedEffect(wornHuds) {
        detachedSessionHuds = reconcileDetachedSessionHuds(detachedSessionHuds, wornHuds)
    }
    LaunchedEffect(displayedHud) {
        if (displayedHud == null) {
            hudEditLayoutMode = false
            hudPanExpanded = false
        }
    }
}

/**
 * Executes an active world capture request with strict thread confinement:
 * - [captureDiagnostics] and [captureViewportSnapshot] always run on [mainDispatcher] so renderer
 *   state and `SurfaceView` / `PixelCopy` are only accessed on the Android main thread.
 * - [resolveObjectNames], [avatarComplexitySummary], and Markdown/JSON report formatting run on
 *   [backgroundDispatcher] so UI frame pacing is never stalled.
 */
internal suspend fun executeActiveWorldCapture(
    includeScene: Boolean,
    includeSnapshot: Boolean,
    resolveMissingNames: Boolean,
    captureDiagnostics: () -> SceneDiagnosticsSnapshot,
    resolveObjectNames: suspend (List<Pair<Long, UUID?>>) -> Unit,
    avatarComplexitySummary: () -> AvatarComplexitySummary?,
    captureViewportSnapshot: suspend () -> CapturedSnapshot?,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    backgroundDispatcher: CoroutineDispatcher = Dispatchers.Default,
): ViewerHost.CapturedWorldSceneBundle {
    var sceneMd = ""
    var sceneJson = ""
    var objCount = 0
    var drawnCount = 0
    if (includeScene) {
        val initial = withContext(mainDispatcher) {
            captureDiagnostics()
        }
        val rawFinalSnap = if (resolveMissingNames && initial.missingNameRequests.isNotEmpty()) {
            withContext(backgroundDispatcher) {
                resolveObjectNames(initial.missingNameRequests)
            }
            withContext(mainDispatcher) {
                captureDiagnostics()
            }
        } else {
            initial
        }
        val formatted = withContext(backgroundDispatcher) {
            val finalSnap = if (rawFinalSnap.avatarComplexity == null) {
                avatarComplexitySummary()?.let { rawFinalSnap.copy(avatarComplexity = it) } ?: rawFinalSnap
            } else {
                rawFinalSnap
            }
            Triple(
                SceneDiagnosticsFormatter.toFullSceneMarkdown(finalSnap),
                SceneDiagnosticsFormatter.toJson(finalSnap),
                finalSnap.regionObjectCount to finalSnap.drawnCount,
            )
        }
        sceneMd = formatted.first
        sceneJson = formatted.second
        objCount = formatted.third.first
        drawnCount = formatted.third.second
    }
    val capturedSnap: CapturedSnapshot? = if (includeSnapshot) {
        withContext(mainDispatcher) {
            captureViewportSnapshot()
        }
    } else {
        null
    }
    return ViewerHost.CapturedWorldSceneBundle(
        sceneReportMarkdown = sceneMd,
        sceneReportJson = sceneJson,
        sceneObjectCount = objCount,
        sceneDrawnCount = drawnCount,
        snapshot = capturedSnap,
    )
}

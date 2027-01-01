package app.linkpoint.viewer.ui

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
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.PointerCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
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
        desktopFloaterFocused,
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
            desktopFloaterFocused = desktopFloaterFocused,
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
        if (shouldRestoreViewportFocusAfterImeHide(
                wasImeVisible = wasImeVisible,
                imeVisible = imeVisible,
                isActive = isActive,
                isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                worldInputOverlaySuppressed = worldInputOverlaySuppressed,
                desktopFloaterFocused = desktopFloaterFocused,
                isSplitCockpitDocked = currentSplitCockpitDocked,
                dockedPanelOpen = dockedPanelOpen,
            )
        ) {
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
                redactSnapshot = { snapshot ->
                    val rlvaActive = host.rlvaEnabled.value
                    val policy = RlvaPrivacyRedactor.resolve(rlvaActive, host.session.rlva)
                    val hoverTextPredicate: ((UUID?, Boolean) -> Boolean)? = if (rlvaActive) {
                        { objectId, isHud -> host.session.rlva.canShowHoverTextForObject(objectId, isHud) }
                    } else {
                        null
                    }
                    RlvaPrivacyRedactor.redactDiagnosticsSnapshot(
                        snapshot = snapshot,
                        policy = policy,
                        canShowHoverTextForObject = hoverTextPredicate,
                    )
                },
                filterMissingNameRequests = { snapshot ->
                    val policy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, host.session.rlva)
                    RlvaPrivacyRedactor.filterMissingNameRequests(snapshot, policy)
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
    AudioPredictiveBackHandler(
        enabled = isActive && (timelapseDimScreenActive || diagnosticPickMode || hud2dEditLayoutMode || hudEditLayoutMode || showSnapshotPreview || showContactSheetStudio || hudMenuOpen || camControlsExpanded || arSpatialInspectorSubject != null || editorSpatialPinDraft != null || inspectedSpatialPinId != null || visualLensTarget != null || inspectAvatarAttachmentsTarget != null || sharedMediaTarget != null || quickBuyTarget != null || selectedPick != null || activeTool != ActiveWorldTool.NONE || cameraPassthroughState.active || chatMiniFeedExpanded || isCameraDecoupled || releaseViewportFocusOnBack),
        sound = null,
        onProgress = { event ->
            worldBackPreviewState.onEvent(
                event = event,
                reducedMotion = worldReducedMotion,
            )
        },
        onCancel = {
            worldBackPreviewState.onCancelled(reducedMotion = worldReducedMotion)
        },
        onCommit = {
            val target = resolveWorldBackDismissTarget(
                timelapseDimScreenActive = timelapseDimScreenActive,
                diagnosticPickMode = diagnosticPickMode,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                hudEditLayoutMode = hudEditLayoutMode,
                showSnapshotPreview = showSnapshotPreview,
                showContactSheetStudio = showContactSheetStudio,
                hudMenuOpen = hudMenuOpen,
                camControlsExpanded = camControlsExpanded,
                hasArSpatialInspectorSubject = arSpatialInspectorSubject != null,
                hasEditorSpatialPinDraft = editorSpatialPinDraft != null,
                hasInspectedSpatialPin = inspectedSpatialPinId != null,
                hasVisualLensTarget = visualLensTarget != null,
                hasInspectAvatarAttachmentsTarget = inspectAvatarAttachmentsTarget != null,
                hasSharedMediaTarget = sharedMediaTarget != null,
                hasQuickBuyTarget = quickBuyTarget != null,
                hasSelectedPick = selectedPick != null,
                hasActiveTool = activeTool != ActiveWorldTool.NONE,
                cameraPassthroughActive = cameraPassthroughState.active,
                chatMiniFeedExpanded = chatMiniFeedExpanded,
                isCameraDecoupled = isCameraDecoupled,
            )
            when (target) {
                WorldBackDismissTarget.TIMELAPSE_DIM_SCREEN -> timelapseDimScreenDismissed = true

                WorldBackDismissTarget.DIAGNOSTIC_PICK -> diagnosticPickMode = false

                WorldBackDismissTarget.HUD_2D_EDIT_LAYOUT -> exitHud2dEditLayoutMode()

                WorldBackDismissTarget.HUD_EDIT_LAYOUT -> hudEditLayoutMode = false

                WorldBackDismissTarget.SNAPSHOT_PREVIEW -> clearSnapshotPreview()

                WorldBackDismissTarget.CONTACT_SHEET_STUDIO -> {
                    if (contactSheetCanDismiss) {
                        clearContactSheetStudio()
                    }
                }

                WorldBackDismissTarget.HUD_MENU -> hudMenuOpen = false

                // WorldToolAndSessionEffects emits DRAWER_CLOSE when camControlsExpanded becomes false.
                WorldBackDismissTarget.CAM_CONTROLS -> camControlsExpanded = false

                WorldBackDismissTarget.AR_SPATIAL_INSPECTOR -> arSpatialInspectorSubject = null

                WorldBackDismissTarget.EDITOR_SPATIAL_PIN_DRAFT -> editorSpatialPinDraft = null

                WorldBackDismissTarget.INSPECTED_SPATIAL_PIN -> inspectedSpatialPinId = null

                WorldBackDismissTarget.VISUAL_LENS -> visualLensTarget = null

                WorldBackDismissTarget.INSPECT_AVATAR_ATTACHMENTS -> inspectAvatarAttachmentsTarget = null

                WorldBackDismissTarget.SHARED_MEDIA -> {
                    sharedMediaTarget = null
                    host.session.clearObjectMediaFocus()
                }

                WorldBackDismissTarget.QUICK_BUY -> quickBuyTarget = null

                WorldBackDismissTarget.SELECTED_PICK -> selectedPick = null

                // WorldToolAndSessionEffects emits DRAWER_CLOSE when activeTool transitions to NONE.
                WorldBackDismissTarget.ACTIVE_TOOL -> {
                    if (canDismissActiveDockedTool()) {
                        activeTool = ActiveWorldTool.NONE
                    }
                }

                WorldBackDismissTarget.CAMERA_PASSTHROUGH -> exitCameraPassthrough()

                WorldBackDismissTarget.CHAT_MINI_FEED -> chatMiniFeedExpanded = false

                // Non-overlay camera recenter intentionally stays quiet (no drawer close cue).
                WorldBackDismissTarget.CAMERA_RECENTER -> {
                    renderer.cameraRig.resetToDefault(host.session.bodyYawRadians)
                }

                // Non-overlay viewport focus release intentionally stays quiet (no drawer close cue).
                WorldBackDismissTarget.RELEASE_VIEWPORT_FOCUS -> {
                    releaseViewportFocusToHud()
                }
            }
            if (target.emitsDrawerCloseAudio) {
                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            }
            worldBackPreviewState.onCompleted()
        },
    )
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
            renderer.tapFocusPickMode = false
            renderer.onTapFocusPick = null
            renderer.boxSelectModeEnabled = false
            renderer.onMarqueeRectChanged = null
            renderer.onMarqueeSelectionResult = null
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
    LaunchedEffect(wornHuds, detachedSessionHuds) {
        val reconciled = reconcileDetachedSessionHuds(detachedSessionHuds, wornHuds)
        if (reconciled != detachedSessionHuds) {
            detachedSessionHuds = reconciled
        }
    }
    LaunchedEffect(displayedHud) {
        if (displayedHud == null) {
            hudEditLayoutMode = false
            hudPanExpanded = false
        }
    }
}

internal enum class WorldBackDismissTarget(val emitsDrawerCloseAudio: Boolean) {
    TIMELAPSE_DIM_SCREEN(true),
    DIAGNOSTIC_PICK(true),
    HUD_2D_EDIT_LAYOUT(true),
    HUD_EDIT_LAYOUT(true),
    SNAPSHOT_PREVIEW(true),
    CONTACT_SHEET_STUDIO(true),
    HUD_MENU(true),
    CAM_CONTROLS(false),
    AR_SPATIAL_INSPECTOR(true),
    EDITOR_SPATIAL_PIN_DRAFT(true),
    INSPECTED_SPATIAL_PIN(true),
    VISUAL_LENS(true),
    INSPECT_AVATAR_ATTACHMENTS(true),
    SHARED_MEDIA(true),
    QUICK_BUY(true),
    SELECTED_PICK(true),
    ACTIVE_TOOL(false),
    CAMERA_PASSTHROUGH(true),
    CHAT_MINI_FEED(true),
    CAMERA_RECENTER(false),
    RELEASE_VIEWPORT_FOCUS(false),
}

internal fun resolveWorldBackDismissTarget(
    timelapseDimScreenActive: Boolean = false,
    diagnosticPickMode: Boolean = false,
    hud2dEditLayoutMode: Boolean = false,
    hudEditLayoutMode: Boolean = false,
    showSnapshotPreview: Boolean = false,
    showContactSheetStudio: Boolean = false,
    hudMenuOpen: Boolean = false,
    camControlsExpanded: Boolean = false,
    hasArSpatialInspectorSubject: Boolean = false,
    hasEditorSpatialPinDraft: Boolean = false,
    hasInspectedSpatialPin: Boolean = false,
    hasVisualLensTarget: Boolean = false,
    hasInspectAvatarAttachmentsTarget: Boolean = false,
    hasSharedMediaTarget: Boolean = false,
    hasQuickBuyTarget: Boolean = false,
    hasSelectedPick: Boolean = false,
    hasActiveTool: Boolean = false,
    cameraPassthroughActive: Boolean = false,
    chatMiniFeedExpanded: Boolean = false,
    isCameraDecoupled: Boolean = false,
): WorldBackDismissTarget = when {
    timelapseDimScreenActive -> WorldBackDismissTarget.TIMELAPSE_DIM_SCREEN
    diagnosticPickMode -> WorldBackDismissTarget.DIAGNOSTIC_PICK
    hud2dEditLayoutMode -> WorldBackDismissTarget.HUD_2D_EDIT_LAYOUT
    hudEditLayoutMode -> WorldBackDismissTarget.HUD_EDIT_LAYOUT
    showSnapshotPreview -> WorldBackDismissTarget.SNAPSHOT_PREVIEW
    showContactSheetStudio -> WorldBackDismissTarget.CONTACT_SHEET_STUDIO
    hudMenuOpen -> WorldBackDismissTarget.HUD_MENU
    camControlsExpanded -> WorldBackDismissTarget.CAM_CONTROLS
    hasArSpatialInspectorSubject -> WorldBackDismissTarget.AR_SPATIAL_INSPECTOR
    hasEditorSpatialPinDraft -> WorldBackDismissTarget.EDITOR_SPATIAL_PIN_DRAFT
    hasInspectedSpatialPin -> WorldBackDismissTarget.INSPECTED_SPATIAL_PIN
    hasVisualLensTarget -> WorldBackDismissTarget.VISUAL_LENS
    hasInspectAvatarAttachmentsTarget -> WorldBackDismissTarget.INSPECT_AVATAR_ATTACHMENTS
    hasSharedMediaTarget -> WorldBackDismissTarget.SHARED_MEDIA
    hasQuickBuyTarget -> WorldBackDismissTarget.QUICK_BUY
    hasSelectedPick -> WorldBackDismissTarget.SELECTED_PICK
    hasActiveTool -> WorldBackDismissTarget.ACTIVE_TOOL
    cameraPassthroughActive -> WorldBackDismissTarget.CAMERA_PASSTHROUGH
    chatMiniFeedExpanded -> WorldBackDismissTarget.CHAT_MINI_FEED
    isCameraDecoupled -> WorldBackDismissTarget.CAMERA_RECENTER
    else -> WorldBackDismissTarget.RELEASE_VIEWPORT_FOCUS
}

/**
 * Executes an active world capture request with strict thread confinement:
 * - [captureDiagnostics] and [captureViewportSnapshot] always run on [mainDispatcher] so renderer
 *   state and `SurfaceView` / `PixelCopy` are only accessed on the Android main thread.
 * - [filterMissingNameRequests], [resolveObjectNames], [avatarComplexitySummary], [redactSnapshot],
 *   and Markdown/JSON report formatting run on [backgroundDispatcher] so UI frame pacing is never
 *   stalled.
 */
internal suspend fun executeActiveWorldCapture(
    includeScene: Boolean,
    includeSnapshot: Boolean,
    resolveMissingNames: Boolean,
    captureDiagnostics: () -> SceneDiagnosticsSnapshot,
    resolveObjectNames: suspend (List<Pair<Long, UUID?>>) -> Unit,
    avatarComplexitySummary: () -> AvatarComplexitySummary?,
    captureViewportSnapshot: suspend () -> CapturedSnapshot?,
    redactSnapshot: (SceneDiagnosticsSnapshot) -> SceneDiagnosticsSnapshot = { it },
    filterMissingNameRequests: (SceneDiagnosticsSnapshot) -> List<Pair<Long, UUID?>> = { it.missingNameRequests },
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
        val missingNameRequests = if (resolveMissingNames && initial.missingNameRequests.isNotEmpty()) {
            withContext(backgroundDispatcher) {
                filterMissingNameRequests(initial)
            }
        } else {
            emptyList()
        }
        val rawFinalSnap = if (missingNameRequests.isNotEmpty()) {
            withContext(backgroundDispatcher) {
                resolveObjectNames(missingNameRequests)
            }
            withContext(mainDispatcher) {
                captureDiagnostics()
            }
        } else {
            initial
        }
        val formatted = withContext(backgroundDispatcher) {
            val withComplexity = if (rawFinalSnap.avatarComplexity == null) {
                avatarComplexitySummary()?.let { rawFinalSnap.copy(avatarComplexity = it) } ?: rawFinalSnap
            } else {
                rawFinalSnap
            }
            val finalSnap = redactSnapshot(withComplexity)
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

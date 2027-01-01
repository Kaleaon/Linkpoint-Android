package app.linkpoint.viewer.ui

import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.isVisible
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.world.PointerCaptureStateTracker
import app.linkpoint.viewer.world.WorldSurfaceView

internal fun handleViewportTouchDownRecapture(
    desktopModalOverlayOpen: Boolean,
    pointerCaptured: Boolean,
    pointerCaptureTracker: PointerCaptureStateTracker,
    requestViewportFocus: () -> Unit,
    evaluatePointerCapturePolicy: (desktopFloaterFocusedOverride: Boolean) -> Boolean,
    syncPointerCapture: (Boolean) -> Unit,
) {
    requestViewportFocus()
    val shouldCapture = evaluatePointerCapturePolicy(desktopModalOverlayOpen)
    if (pointerCaptureTracker.shouldRecaptureOnViewportClick(
            shouldCapture = shouldCapture,
            pointerCaptured = pointerCaptured,
        )
    ) {
        pointerCaptureTracker.onPolicyUpdated(shouldCapture)
        syncPointerCapture(true)
    }
}

internal val LocalPipViewportBoundsReporter =
    staticCompositionLocalOf<((PictureInPicturePolicy.PipViewportBounds?) -> Unit)?> { null }

internal fun readVisibleViewportBounds(view: View): PictureInPicturePolicy.PipViewportBounds? {
    if (!view.isAttachedToWindow || !view.isShown || view.visibility != View.VISIBLE) {
        return null
    }
    val rect = Rect()
    if (!view.getGlobalVisibleRect(rect) || rect.isEmpty) {
        return null
    }
    val bounds = PictureInPicturePolicy.PipViewportBounds(
        left = rect.left,
        top = rect.top,
        right = rect.right,
        bottom = rect.bottom,
    )
    return bounds.takeIf { PictureInPicturePolicy.isValidViewportBounds(it) }
}

/**
 * Tracks live window-relative bounds and visibility of a [WorldSurfaceView] via
 * [View.OnLayoutChangeListener] and [View.OnAttachStateChangeListener], clearing reported bounds
 * whenever the surface is hidden, detached, or released.
 */
internal class WorldViewportPipBoundsTracker(
    private var onBoundsChanged: ((PictureInPicturePolicy.PipViewportBounds?) -> Unit)? = null,
) {
    private var attachedView: View? = null

    private val layoutChangeListener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        reportCurrentBounds(view)
    }

    private val attachStateChangeListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            reportCurrentBounds(v)
        }

        override fun onViewDetachedFromWindow(v: View) {
            onBoundsChanged?.invoke(null)
        }
    }

    fun updateReporter(reporter: ((PictureInPicturePolicy.PipViewportBounds?) -> Unit)?) {
        onBoundsChanged = reporter
    }

    fun attach(view: View) {
        if (attachedView === view) {
            reportCurrentBounds(view)
            return
        }
        attachedView?.let { detach(it) }
        attachedView = view
        view.addOnLayoutChangeListener(layoutChangeListener)
        view.addOnAttachStateChangeListener(attachStateChangeListener)
        reportCurrentBounds(view)
    }

    fun sync(view: View) {
        reportCurrentBounds(view)
    }

    fun detach(view: View) {
        view.removeOnLayoutChangeListener(layoutChangeListener)
        view.removeOnAttachStateChangeListener(attachStateChangeListener)
        if (attachedView === view) {
            attachedView = null
        }
        onBoundsChanged?.invoke(null)
    }

    private fun reportCurrentBounds(view: View) {
        onBoundsChanged?.invoke(readVisibleViewportBounds(view))
    }
}

@Composable
internal fun WorldScreenState.WorldViewportSurface(
    boxScope: BoxScope,
) {
    with(boxScope) {
        val transparentSurfaceActive = cameraPassthroughState.isCameraXActive
        if (transparentSurfaceActive && showPrimarySurface && arSpatialInspectorSubject == null) {
            CameraPassthroughPreviewLayer(
                lens = passthroughLens,
                lifecycleOwner = owner,
                onPreviewViewChanged = { passthroughPreviewViewRef = it },
                onCameraError = { err -> passthroughCameraError = err },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("world_camera_passthrough_preview"),
                deviceTier = deviceTier,
            )
        }
        val currentPipBoundsReporter by rememberUpdatedState(LocalPipViewportBoundsReporter.current)
        key(renderEngineBackend, filamentGraphicsApi, transparentSurfaceActive) {
            key(selection.first) {
                if (selection.second.requestedBackend == renderEngineBackend &&
                    selection.second.requestedFilamentApi == filamentGraphicsApi
                ) {
                    val pipBoundsTracker = remember {
                        WorldViewportPipBoundsTracker { bounds ->
                            currentPipBoundsReporter?.invoke(bounds)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .semantics(mergeDescendants = false) {}
                            .testTag("world_surface_view"),
                    ) {
                        AndroidView(
                            factory = { c ->
                                WorldSurfaceView(c).also { sv ->
                                    if (transparentSurfaceActive) {
                                        sv.setZOrderMediaOverlay(true)
                                        sv.holder.setFormat(PixelFormat.TRANSLUCENT)
                                    } else {
                                        sv.setZOrderMediaOverlay(false)
                                        sv.holder.setFormat(PixelFormat.OPAQUE)
                                    }
                                    val baseVisibility = if (isActive) View.VISIBLE else View.GONE
                                    sv.visibility = if (hidePrimarySurfaceForExternal) View.GONE else baseVisibility
                                    surfaceViewRef = sv
                                    pipBoundsTracker.updateReporter { bounds ->
                                        currentPipBoundsReporter?.invoke(bounds)
                                    }
                                    pipBoundsTracker.attach(sv)
                                    sv.onViewportFocusChanged = { gained ->
                                        surfaceHasViewFocus = gained
                                    }
                                    sv.onWindowFocusStateChanged = { newFocus ->
                                        surfaceHasViewFocus = newFocus == null || newFocus === sv
                                    }
                                    sv.onViewportTouchDown = {
                                        handleViewportTouchDownRecapture(
                                            desktopModalOverlayOpen = desktopModalOverlayOpen,
                                            pointerCaptured = host.worldInput.pointerCaptured.value,
                                            pointerCaptureTracker = pointerCaptureTracker,
                                            requestViewportFocus = { requestViewportFocus(clearComposeFocus = true) },
                                            evaluatePointerCapturePolicy = { override ->
                                                evaluatePointerCapturePolicy(desktopFloaterFocusedOverride = override)
                                            },
                                            syncPointerCapture = { capture ->
                                                surfaceViewRef?.syncPointerCapture(capture)
                                            },
                                        )
                                    }
                                    sv.shouldConsumePrimaryMouseClickForRecapture = {
                                        pointerCaptureTracker.shouldRecaptureOnViewportClick(
                                            shouldCapture = evaluatePointerCapturePolicy(
                                                desktopFloaterFocusedOverride = desktopModalOverlayOpen,
                                            ),
                                            pointerCaptured = host.worldInput.pointerCaptured.value,
                                        )
                                    }
                                    sv.onStylusHover = { action, x, y ->
                                        dragAndStylusState.onStylusHover(
                                            action = action,
                                            x = x,
                                            y = y,
                                            enabled = latestIsActive && !latestIsInPip && !currentAnyOverlayOpen,
                                            renderer = renderer,
                                            host = host,
                                            scope = scope,
                                        )
                                    }
                                    sv.onStylusHoverPrimaryButton = { x, y ->
                                        if (latestIsActive && !latestIsInPip && !currentAnyOverlayOpen) {
                                            val _ = renderer.requestStylusContextPick(x, y)
                                        }
                                    }
                                    sv.onCapturedPointerDelta = { dx, dy ->
                                        renderer.cameraRig.handleTouchDrag(dx, dy)
                                    }
                                    sv.onCapturedPointerPrimaryAction = { pressed ->
                                        if (pressed) {
                                            val scriptControls = host.session.scriptControls.value
                                            if (scriptControls.hasButtonCapture) {
                                                touchFirePressed = true
                                            } else if (diagnosticPickMode) {
                                                val _ = renderer.pickDiagnosticCenter()
                                            } else if (!renderer.activateFocusedHudPrim()) {
                                                val hit = renderer.pickCenter()
                                                if (hit != null) {
                                                    val targetId = hit.fullId ?: hit.obj.fullId
                                                    if (!hit.isAvatar) {
                                                        host.session.requestObjectProperties(hit.obj.localId, targetId)
                                                    } else if (targetId != null) {
                                                        host.session.requestAgentName(targetId)
                                                    }
                                                    openPick(hit)
                                                } else {
                                                    touchFirePressed = true
                                                }
                                            }
                                        } else {
                                            touchFirePressed = false
                                        }
                                    }
                                    sv.onCapturedPointerScroll = { vscroll ->
                                        val _ = host.worldInput.dispatchMouseScrollDirect(vscroll)
                                    }
                                    sv.onMouseScroll = { vscroll ->
                                        host.worldInput.dispatchMouseScrollDirect(vscroll)
                                    }
                                    sv.onPointerCaptureStateChanged = { hasCapture ->
                                        host.worldInput.setPointerCaptured(hasCapture)
                                    }
                                    sv.setViewportPointerSuppressed(
                                        !latestIsActive || latestIsInPip || currentAnyOverlayOpen || (hud2dEditLayoutMode && !zenMode),
                                    )
                                    renderer.antiAliasingMode = host.antiAliasingMode.value
                                    renderer.batterySaverEnabled = host.batterySaverEnabled.value
                                    renderer.attach(sv)
                                    if (isActive && !anyOverlayOpen && !desktopFloaterFocused) {
                                        sv.post {
                                            if (sv.isAttachedToWindow && sv.isVisible && !anyOverlayOpen && !composeHudFocused && !desktopFloaterFocused && !host.worldInput.textInputFocused) {
                                                sv.requestFocus()
                                            }
                                        }
                                    }
                                }
                            },
                            update = { sv ->
                                val desiredVisibility = if (showPrimarySurface) View.VISIBLE else View.GONE
                                if (sv.visibility != desiredVisibility) {
                                    sv.visibility = desiredVisibility
                                    if (desiredVisibility == View.VISIBLE && !anyOverlayOpen && !composeHudFocused && !desktopFloaterFocused && !host.worldInput.textInputFocused) {
                                        sv.post {
                                            if (sv.isAttachedToWindow && sv.isVisible && !anyOverlayOpen && !composeHudFocused && !desktopFloaterFocused && !host.worldInput.textInputFocused) {
                                                sv.requestFocus()
                                            }
                                        }
                                    }
                                }
                                if (showPrimarySurface) {
                                    val currentFocus = hostWindowView.findFocus()
                                    if (currentFocus == null || currentFocus === sv) {
                                        surfaceHasViewFocus = true
                                    }
                                }
                                pipBoundsTracker.updateReporter { bounds ->
                                    currentPipBoundsReporter?.invoke(bounds)
                                }
                                pipBoundsTracker.sync(sv)
                            },
                            onRelease = { sv ->
                                pipBoundsTracker.detach(sv)
                                sv.onStylusHover = null
                                sv.onStylusHoverPrimaryButton = null
                                sv.onMouseScroll = null
                                sv.isViewportPointerSuppressedProvider = null
                                sv.setViewportPointerSuppressed(false)
                                sv.shouldConsumePrimaryMouseClickForRecapture = null
                                pointerCaptureTracker.onPolicyUpdated(false)
                                mouselookRecapturePromptVisible = false
                                sv.syncPointerCapture(false)
                                if (surfaceViewRef === sv) {
                                    surfaceViewRef = null
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

internal fun shouldShowWorldRadialPieMenu(
    hasSelectedPick: Boolean,
    presentation: WorldPickPresentation,
    isInPip: Boolean,
    zenMode: Boolean,
    hud2dEditLayoutMode: Boolean,
    cameraPassthroughActive: Boolean,
    isHidingCaptureOverlaysForSnapshot: Boolean,
    showSnapshotPreview: Boolean,
    capturing360: Boolean,
): Boolean = hasSelectedPick &&
    presentation == WorldPickPresentation.RADIAL_PIE &&
    !isInPip &&
    !zenMode &&
    !hud2dEditLayoutMode &&
    !cameraPassthroughActive &&
    !isHidingCaptureOverlaysForSnapshot &&
    !showSnapshotPreview &&
    !capturing360

@Composable
internal fun WorldScreenState.WorldRadialAndCaptureOverlays(
    boxScope: BoxScope,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
    dockedTrailingDrawerActive: Boolean = false,
) {
    val actionWheelHorizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive)
    with(boxScope) {
        val radialPick = selectedPick
        if (
            radialPick != null &&
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = selectedPickPresentation,
                isInPip = isInPip,
                zenMode = zenMode,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                cameraPassthroughActive = cameraPassthroughState.active,
                isHidingCaptureOverlaysForSnapshot = isHidingCaptureOverlaysForSnapshot,
                showSnapshotPreview = showSnapshotPreview,
                capturing360 = capturing360,
            )
        ) {
            WorldRadialPieMenu(
                host = host,
                hit = radialPick,
                onOpenMoreActions = { selectedPickPresentation = WorldPickPresentation.ACTION_SHEET },
                onOpenProfile = { profileId, profileName ->
                    selectedPick = null
                    host.openProfile(profileId, profileName)
                },
                onInspectAttachments = { avatarId, avatarLocalId, avatarName ->
                    selectedPick = null
                    inspectAvatarAttachmentsTarget = InspectAvatarAttachmentsTarget(
                        avatarId = avatarId,
                        avatarLocalId = avatarLocalId,
                        fallbackDisplayName = avatarName,
                    )
                },
                onSelectPick = { nextHit -> selectedPick = nextHit },
                onInspectPickedAttachment = { attachmentHit ->
                    selectedPick = attachmentHit
                    selectedPickPresentation = WorldPickPresentation.ACTION_SHEET
                },
                onDismiss = { selectedPick = null },
                modifier = Modifier.fillMaxSize(),
                shellOverlayInsets = shellOverlayInsets,
            )
        }

        if (
            !isInPip &&
            !hud2dEditLayoutMode &&
            !isHidingCaptureOverlaysForSnapshot &&
            !showSnapshotPreview &&
            !capturing360
        ) {
            GamepadActionWheelOverlay(
                host = host,
                renderer = renderer,
                onToggleTool = { tool -> toggleTool(tool) },
                horizontalAnchor = actionWheelHorizontalAnchor,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Static opaque scrim during 6-face 360° panorama capture so 6 rapid camera flips never flash (WCAG 2.3.1).
        if (capturing360) {
            WorldPanoramaCaptureScrim(modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
internal fun WorldPanoramaCaptureScrim(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        containerColor = cs.background,
        contentColor = cs.onBackground,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = true,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        allowSurfaceTreatment = false,
        modifier = modifier
            .fillMaxSize()
            .testTag("world_panorama_capture_scrim"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        HingeSafeOverlayFrame(
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            paneContentAlignment = Alignment.Center,
            paneTestTag = "world_panorama_capture_hinge_pane",
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(LocalLinkpointDensity.current.controlHorizontalPadding)
                    .testTag("world_panorama_capture_status"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.PublicGlobe,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("world_panorama_capture_icon"),
                )
                Text(
                    text = stringResource(R.string.world_world_capturing_360_panorama),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(top = LocalLinkpointDensity.current.cardPadding)
                        .testTag("world_panorama_capture_title"),
                )
                Text(
                    text = stringResource(R.string.world_world_holding_steady_display_while_6),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(top = LocalLinkpointDensity.current.microSpacing)
                        .testTag("world_panorama_capture_subtitle"),
                )
            }
        }
    }
}

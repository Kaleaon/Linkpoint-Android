package app.linkpoint.viewer.ui

import android.graphics.PixelFormat
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.world.WorldSurfaceView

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
        key(renderEngineBackend, filamentGraphicsApi, transparentSurfaceActive) {
            key(selection.first) {
                if (selection.second.requestedBackend == renderEngineBackend &&
                    selection.second.requestedFilamentApi == filamentGraphicsApi
                ) {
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
                                    sv.onViewportFocusChanged = { gained ->
                                        surfaceHasViewFocus = gained
                                    }
                                    sv.onWindowFocusStateChanged = { newFocus ->
                                        surfaceHasViewFocus = newFocus == null || newFocus === sv
                                    }
                                    sv.onViewportTouchDown = {
                                        requestViewportFocus(clearComposeFocus = true)
                                        val shouldCapture = evaluatePointerCapturePolicy()
                                        if (pointerCaptureTracker.shouldRecaptureOnViewportClick(
                                                shouldCapture = shouldCapture,
                                                pointerCaptured = host.worldInput.pointerCaptured.value,
                                            )
                                        ) {
                                            pointerCaptureTracker.onPolicyUpdated(shouldCapture)
                                            surfaceViewRef?.syncPointerCapture(true)
                                        }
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
                            },
                            onRelease = { sv ->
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

@Composable
internal fun WorldScreenState.WorldRadialAndCaptureOverlays(
    boxScope: BoxScope,
) {
    val cs = MaterialTheme.colorScheme
    with(boxScope) {
        val radialPick = selectedPick
        if (radialPick != null && !isInPip && selectedPickPresentation == WorldPickPresentation.RADIAL_PIE) {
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
            )
        }

        // Static opaque scrim during 6-face 360° panorama capture so 6 rapid camera flips never flash (WCAG 2.3.1).
        if (capturing360) {
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = cs.background,
                contentColor = cs.onBackground,
                useDefaultBorder = false,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                allowSurfaceTreatment = false,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("world_panorama_capture_scrim"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(LocalLinkpointDensity.current.controlHorizontalPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(40.dp),
                    )
                    Text(
                        text = stringResource(R.string.world_world_capturing_360_panorama),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = LocalLinkpointDensity.current.cardPadding),
                    )
                    Text(
                        text = stringResource(R.string.world_world_holding_steady_display_while_6),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing),
                    )
                }
            }
        }
    }
}

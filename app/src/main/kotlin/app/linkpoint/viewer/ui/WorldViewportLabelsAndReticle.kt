package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.RadialHudCenterReticleStyle
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.drawArtDecoDiamondReticle
import app.linkpoint.viewer.ui.components.drawPipBoyViewportReticle
import app.linkpoint.viewer.ui.components.drawStargatePeripheralChevronTicks
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolveArtDecoRadialHudColors
import app.linkpoint.viewer.ui.components.resolveStargateRadialChevronColors
import app.linkpoint.viewer.ui.components.themedBorder
import kotlinx.coroutines.flow.StateFlow
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun WorldScreenState.WorldViewportLabelsAndReticle(
    boxScope: BoxScope,
    dockedTrailingDrawerActive: Boolean = false,
) {
    with(boxScope) {
        val isolationState = viewportOverlayIsolationState
        val showRegionSpatialPins = shouldShowProjectedSpatialPins(
            privacyShieldActive = privacyShield.isActive,
            hasActiveRegionSpatialPins = activeRegionSpatialPins.isNotEmpty(),
        )
        // Projected 2D hover text & avatar nameplate overlay: strictly above WorldSurfaceView
        // and beneath the RLVa vision-sphere scrim, center reticle, and HUD controls.
        ProjectedWorldLabelOverlay(
            labelsFlow = renderer.projectedWorldLabels,
            visible = shouldShowProjectedWorldLabels(
                isolationState = isolationState,
                showHoverText = effectiveShowHoverText,
                showAvatarNameplates = effectiveShowAvatarNameplates,
                showChatBubbles = effectiveShowChatBubbles,
                showVoiceCaptionBubbles = effectiveShowVoiceCaptionBubbles,
                complexityXRayEnabled = complexityXRayEnabled,
                objectBudgetXRayEnabled = objectBudgetXRayEnabled,
                privacyShieldActive = privacyShield.isActive,
                showRegionSpatialPins = showRegionSpatialPins,
            ),
            allowAvatarNames = allowAnyAvatarNameplates && !privacyShield.isActive,
            allowChatBubbles = effectiveShowChatBubbles,
            allowVoiceCaptionBubbles = effectiveShowVoiceCaptionBubbles,
            chatBubbleOpacity = chatBubbleOpacity,
            complexityXRayEnabled = complexityXRayEnabled,
            onSelectXRayAvatar = { label ->
                resolveXRayAvatarPickHit(host.session.scene, label)?.let { openPick(it, preferRadial = false) }
            },
            objectBudgetXRayEnabled = objectBudgetXRayEnabled && !privacyShield.isActive,
            onSelectBudgetObject = { label ->
                val scope = host.session.currentParcelBudgetScope()
                val objectId = label.objectFullId
                val obj = host.session.scene.get(label.localId)
                if (!privacyShield.isActive && objectId != null && obj != null && obj.fullId == objectId &&
                    scope?.containsRoot(obj) == true
                ) {
                    host.setParcelBudgetFocusLocalId(label.localId)
                    openTool(ActiveWorldTool.PARCEL_BUDGET)
                }
            },
            showSpatialPins = showRegionSpatialPins,
            selectedSpatialPinId = inspectedSpatialPinId,
            onSelectSpatialPin = { pinId -> openInspectSpatialPin(pinId) },
        )

        ProjectedLookAtCrosshairOverlay(
            crosshairsFlow = renderer.projectedLookAtCrosshairs,
            visible = shouldShowProjectedLookAtCrosshairOverlay(
                isolationState = isolationState,
                showLookAtCrosshairs = showLookAtCrosshairs,
            ),
            allowAvatarNames = allowAvatarNames && !privacyShield.isActive,
            showLines = showLookAtLines,
        )

        ProjectedPointAtBeamOverlay(
            beamsFlow = renderer.projectedPointAtBeams,
            visible = shouldShowProjectedPointAtBeamOverlay(
                isolationState = isolationState,
                privacyShieldActive = privacyShield.isActive,
                showSelectionBeam = showSelectionBeam,
            ),
        )

        ProjectedScriptErrorOverlay(
            badgesFlow = renderer.projectedScriptErrorBadges,
            visible = shouldShowProjectedScriptErrorOverlay(isolationState = isolationState),
            onSelectObject = { objectId ->
                selectedScriptDebugObjectId = objectId
                host.session.markScriptDebugRead(objectId)
                openTool(ActiveWorldTool.SCRIPT_DEBUG)
            },
        )

        ViewportHoverTooltipOverlay(
            hoveredTargetFlow = renderer.hoveredWorldTarget,
            visible = shouldShowViewportHoverTooltipOverlay(
                anyOverlayOpen = anyOverlayOpen,
                pointerCaptured = pointerCaptured,
                isolationState = isolationState,
            ),
        )

        StylusHoverReticleOverlay(
            hoverState = dragAndStylusState.stylusHoverState,
            visible = shouldShowStylusHoverReticleOverlay(
                anyOverlayOpen = anyOverlayOpen,
                isolationState = isolationState,
            ),
        )

        ViewportGizmoOverlay(
            stateFlow = renderer.projectedGizmoState,
            visible = shouldShowViewportGizmoOverlay(
                activeTool = activeTool,
                anyOverlayOpen = anyOverlayOpen,
                isolationState = isolationState,
            ),
            onModeChange = { gizmoMode = it },
            onCoordFrameToggle = {
                host.updateBuildGridSettings { current ->
                    current.copy(frame = current.frame.next())
                }
            },
            onSnapToggle = {
                host.updateBuildGridSettings { current ->
                    current.copy(snapEnabled = !current.snapEnabled)
                }
            },
            onMeasureReset = ::resetMeasurePins,
            onMeasureSwapPins = ::swapMeasurePins,
            onMeasureAvatarSilhouetteToggle = {
                measureShowAvatarSilhouette = !measureShowAvatarSilhouette
            },
            onMeasureAvatarHeightCycle = ::cycleMeasureAvatarHeight,
            topHudClearance = hudTopClearance,
            horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive),
            hudScale = hudOverlayLayout.topEssentialsScale,
        )

        if (shouldShowTerrainSculptTopStatusPill(
                activeTool = activeTool,
                anyOverlayOpen = anyOverlayOpen,
                isolationState = isolationState,
            )
        ) {
            val terrainParcel = host.session.parcel.collectAsStateWithLifecycle().value
            val terrainRegion = host.session.region.collectAsStateWithLifecycle().value
            val terrainCanTerraform = host.session.canTerraformCurrentParcel(
                parcel = terrainParcel,
                region = terrainRegion,
            )
            val regionBlocksTerraform = terrainRegion?.blockTerraform == true
            val screenPadding = LocalLinkpointDensity.current.screenPadding
            val topLeadingClearance = LocalShellTopLeadingClearance.current
            val topCenterClearance = LocalShellTopCenterClearance.current
            val composeDensity = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            val topSafeAreaInsetDp = with(composeDensity) { WindowInsets.safeDrawing.getTop(this).toDp() }
            val safeStartDp = with(composeDensity) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        WindowInsets.safeDrawing.getRight(this, layoutDirection)
                    } else {
                        WindowInsets.safeDrawing.getLeft(this, layoutDirection)
                    }
                    ).toDp()
            }
            val safeEndDp = with(composeDensity) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        WindowInsets.safeDrawing.getLeft(this, layoutDirection)
                    } else {
                        WindowInsets.safeDrawing.getRight(this, layoutDirection)
                    }
                    ).toDp()
            }
            HingeSafeOverlayFrame(
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive),
                paneContentAlignment = Alignment.TopCenter,
                paneTestTag = "terrain_sculpt_top_pill_hinge_pane",
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                val maxPillWidth = if (overlayMetrics.isConstrained) {
                    minOf(420.dp, (overlayMetrics.paneWidthDp - screenPadding * 2).coerceAtLeast(0.dp))
                } else {
                    420.dp
                }
                var terrainPillWidthPx by remember { mutableIntStateOf(0) }
                val effectiveTerrainPillWidthDp = if (terrainPillWidthPx > 0) {
                    with(composeDensity) { terrainPillWidthPx.toDp() }
                } else {
                    minOf(maxPillWidth, 320.dp)
                }
                val effectiveTerrainTopClearance = maxOf(
                    topLeadingClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = hudTopClearance,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = effectiveTerrainPillWidthDp,
                        startPaddingDp = safeStartDp + screenPadding,
                        endPaddingDp = safeEndDp + screenPadding,
                        clearanceGapDp = HUD_SLOT_VERTICAL_GUTTER,
                    ),
                    topCenterClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = hudTopClearance,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = effectiveTerrainPillWidthDp,
                        startPaddingDp = safeStartDp + screenPadding,
                        endPaddingDp = safeEndDp + screenPadding,
                        clearanceGapDp = HUD_SLOT_VERTICAL_GUTTER,
                    ),
                )
                TerrainSculptTopStatusPill(
                    elevationMeters = terrainSculptLiveElevation,
                    lockedHeightMeters = if (terrainSculptAction == app.linkpoint.core.model.TerraformAction.FLATTEN) {
                        terrainSculptLockedHeight
                    } else {
                        null
                    },
                    stylusPressure = terrainSculptStylusPressure,
                    strengthFraction = terrainSculptStrength,
                    canTerraform = terrainCanTerraform,
                    regionBlocksTerraform = regionBlocksTerraform,
                    isConnected = isConnected,
                    undoFeedback = terrainSculptUndoFeedback,
                    onUndo = {
                        val result = runCatching { host.session.undoTerraform() }
                        terrainSculptUndoFeedback = if (result.isSuccess) {
                            performHaptic(app.linkpoint.viewer.ui.components.HapticEffect.CONFIRM)
                            ctx.getString(R.string.world_terrain_sculpt_undo_sent)
                        } else {
                            performHaptic(app.linkpoint.viewer.ui.components.HapticEffect.REJECT)
                            ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)
                        }
                    },
                    onClose = {
                        terrainSculptSampleMode = false
                        activeTool = ActiveWorldTool.NONE
                    },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(
                            top = effectiveTerrainTopClearance,
                            start = screenPadding,
                            end = screenPadding,
                        )
                        .widthIn(max = maxPillWidth)
                        .onSizeChanged { size ->
                            if (size.width != terrainPillWidthPx) {
                                terrainPillWidthPx = size.width
                            }
                        },
                )
            }
        }

        dragAndStylusState.activeWorldDropPreview?.let { preview ->
            CockpitDropZoneOverlay(
                accepted = preview !is WorldDropAction.Rejected,
                label = preview.label.asString(),
                icon = preview.overlayIcon(),
                testTag = "world_drag_drop_overlay",
            )
        }

        // RLVa @setsphere 2D fallback overlay: suppressed automatically whenever Filament or GLES 3.0
        // is enforcing the vision sphere via scene depth, and kept strictly beneath HUD / emergency controls.
        val visionSphere3dDepthActive by renderer.visionSphere3dDepthActive.collectAsStateWithLifecycle()
        RlvaVisionSphereOverlay(
            enabled = rlvaEnabled,
            state = rlvaVisionSphere,
            cameraDistanceFlow = renderer.cameraRig.resolvedEyeDistanceFlow,
            use3dDepthActive = visionSphere3dDepthActive,
            isMouselook = camMode == CameraMode.MOUSELOOK,
        )

        // Non-destructive Phototools viewfinder composition guides and live aspect-frame mask
        // drawn above WorldSurfaceView so PixelCopy captures never burn guides into saved images.
        PhototoolsCompositionOverlay(
            visible = shouldShowPhototoolsCompositionOverlay(
                activeTool = activeTool,
                isolationState = isolationState,
            ),
            guideMode = compositionGuideMode,
            showAspectFrameMask = showAspectFrameMask,
            resolution = selectedSnapshotResolution,
            customSnapshotSize = customSnapshotSize,
            deviceTier = deviceTier,
            captureMode = phototoolsCaptureMode,
            videoResolution = selectedVideoResolution,
        )

        WorldViewportLookCompareHost(this@WorldViewportLabelsAndReticle)

        // Dual-ring center reticle crosshair in Mouselook or when using a game controller
        // (outer reticleHalo + inner primary ring holds >= 3.0:1 over both sunlit and dark 3D scenes).
        WorldCenterReticle(
            isolationState = isolationState,
            isMouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK,
            hardwareActiveFlow = host.worldInput.hardwareActive,
        )

        MouselookRecaptureHint(
            visible = shouldShowMouselookRecaptureHint(
                anyOverlayOpen = anyOverlayOpen,
                mouselookRecapturePromptVisible = mouselookRecapturePromptVisible,
                pointerCaptured = pointerCaptured,
                isMouselook = camMode == CameraMode.MOUSELOOK,
                isolationState = isolationState,
            ),
        )
    }
}

internal fun shouldShowProjectedSpatialPins(
    privacyShieldActive: Boolean,
    hasActiveRegionSpatialPins: Boolean,
): Boolean = !privacyShieldActive && hasActiveRegionSpatialPins

@Composable
private fun BoxScope.WorldCenterReticle(
    isolationState: ViewportOverlayIsolationState,
    isMouselook: Boolean,
    hardwareActiveFlow: StateFlow<Boolean>,
) {
    val hardwareActive by hardwareActiveFlow.collectAsStateWithLifecycle()
    if (shouldShowViewportCenterReticle(
            isMouselook = isMouselook,
            hardwareActive = hardwareActive,
            isolationState = isolationState,
        )
    ) {
        WorldCenterReticleVisual()
    }
}

@Composable
internal fun BoxScope.WorldCenterReticleVisual() {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val tacticalStrokes = remember(look.highContrast) { resolveTacticalStrokeTokens(look.highContrast) }
    when (look.radialHudChrome.centerReticleStyle) {
        RadialHudCenterReticleStyle.CYBERPUNK_OCTAGON -> {
            Canvas(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp)
                    .testTag("world_mouselook_reticle"),
            ) {
                val strokeWidthPx = tacticalStrokes.viewportReticle.toPx()
                val haloPadPx = 2.dp.toPx()
                val radius = (size.minDimension * 0.5f - (strokeWidthPx + haloPadPx) * 0.5f)
                    .coerceAtLeast(1f)
                drawCyberpunkOctagonWireframe(
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                    radius = radius,
                    strokeColor = cs.primary,
                    haloColor = lp.reticleHalo,
                    strokeWidthPx = strokeWidthPx,
                    haloPadPx = haloPadPx,
                )
            }
        }

        RadialHudCenterReticleStyle.PIP_BOY_CROSSHAIR -> {
            val haloColor = resolveViewportDualToneStrokeColors(
                strokeColor = cs.primary,
                preferredHalo = lp.reticleHalo,
                alternateHalo = cs.onSurface,
                highContrast = look.highContrast,
            ).halo
            Canvas(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp)
                    .testTag("world_mouselook_reticle"),
            ) {
                val strokeWidthPx = tacticalStrokes.viewportReticle.toPx()
                val haloPadPx = 2.dp.toPx()
                val tickOverhangPx = 2.dp.toPx()
                val outerInsetPx = (strokeWidthPx + haloPadPx) * 0.5f
                val radius = (size.minDimension * 0.5f - outerInsetPx - tickOverhangPx)
                    .coerceAtLeast(3.dp.toPx())
                drawPipBoyViewportReticle(
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                    radius = radius,
                    strokeColor = cs.primary,
                    haloColor = haloColor,
                    strokeWidthPx = strokeWidthPx,
                    haloPadPx = haloPadPx,
                    tickInnerPx = (radius - 1.dp.toPx()).coerceAtLeast(1f),
                    tickOuterPx = radius + tickOverhangPx,
                )
            }
        }

        RadialHudCenterReticleStyle.STARGATE_TACTICAL -> {
            val density = LocalDensity.current
            val chevronColors = remember(cs, lp, look.highContrast) {
                resolveStargateRadialChevronColors(
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    reticleHalo = lp.reticleHalo,
                    highContrast = look.highContrast,
                )
            }
            val strokeWidthPx = with(density) { 1.5.dp.toPx() }
            val haloPadPx = with(density) { 1.75.dp.toPx() }
            val ringHaloStroke = remember(strokeWidthPx, haloPadPx) {
                Stroke(width = strokeWidthPx + haloPadPx)
            }
            val ringStroke = remember(strokeWidthPx) { Stroke(width = strokeWidthPx) }
            Canvas(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp)
                    .testTag("world_mouselook_reticle"),
            ) {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val tickOverhangPx = 1.75.dp.toPx()
                val outerInsetPx = (strokeWidthPx + haloPadPx) * 0.5f
                val radius = (size.minDimension * 0.5f - outerInsetPx - tickOverhangPx)
                    .coerceAtLeast(3.dp.toPx())
                drawCircle(
                    color = chevronColors.chevronHalo,
                    radius = radius,
                    center = center,
                    style = ringHaloStroke,
                )
                drawCircle(
                    color = chevronColors.secondaryChevron,
                    radius = radius,
                    center = center,
                    style = ringStroke,
                )
                drawStargatePeripheralChevronTicks(
                    center = center,
                    radius = radius,
                    innerOffsetPx = 1.25.dp.toPx(),
                    outerOffsetPx = tickOverhangPx,
                    primaryChevronColor = chevronColors.primaryChevron,
                    secondaryChevronColor = chevronColors.secondaryChevron,
                    haloColor = chevronColors.chevronHalo,
                    primaryStrokePx = 1.5.dp.toPx(),
                    secondaryStrokePx = 1.1.dp.toPx(),
                    haloPadPx = 1.25.dp.toPx(),
                )
                val pipRadius = 1.5.dp.toPx()
                drawCircle(
                    color = chevronColors.chevronHalo,
                    radius = pipRadius + 0.75.dp.toPx(),
                    center = center,
                )
                drawCircle(
                    color = chevronColors.primaryChevron,
                    radius = pipRadius,
                    center = center,
                )
            }
        }

        RadialHudCenterReticleStyle.ART_DECO_DIAMOND -> {
            val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
            val artDecoColors = remember(cs, lp, reducedMotion, look.highContrast) {
                resolveArtDecoRadialHudColors(
                    metallic = lp.metallic,
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    reticleHalo = lp.reticleHalo,
                    alternateHalo = cs.onSurface,
                    reducedMotion = reducedMotion,
                    highContrast = look.highContrast,
                )
            }
            Canvas(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp)
                    .testTag("world_mouselook_reticle"),
            ) {
                val strokeWidthPx = tacticalStrokes.viewportReticle.toPx()
                val haloPadPx = 1.75.dp.toPx()
                val tickOverhangPx = 1.75.dp.toPx()
                val outerInsetPx = (strokeWidthPx + haloPadPx) * 0.5f
                val radius = (size.minDimension * 0.5f - outerInsetPx - tickOverhangPx)
                    .coerceAtLeast(3.dp.toPx())
                drawArtDecoDiamondReticle(
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                    outerRadiusPx = radius,
                    colors = artDecoColors,
                    strokeWidthPx = strokeWidthPx,
                    haloPadPx = haloPadPx,
                    tickInnerPx = (radius - 1.dp.toPx()).coerceAtLeast(1f),
                    tickOuterPx = radius + tickOverhangPx,
                    centerPipHalfExtentPx = 1.75.dp.toPx(),
                    pipHaloPadPx = 0.85.dp.toPx(),
                )
            }
        }

        RadialHudCenterReticleStyle.TERMINAL_CROSSHAIR -> {
            val dualTone = resolveViewportDualToneStrokeColors(
                strokeColor = cs.primary,
                preferredHalo = lp.reticleHalo,
                alternateHalo = cs.onSurface,
                highContrast = look.highContrast,
            )
            val strokeWidthDp = look.controlBorderWidth
            Canvas(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp)
                    .testTag("world_mouselook_reticle"),
            ) {
                val strokeWidthPx = strokeWidthDp.toPx()
                val haloPadPx = 2.dp.toPx()
                val haloStrokeWidthPx = strokeWidthPx + haloPadPx
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val halfHaloStrokePx = haloStrokeWidthPx * 0.5f
                val outerReachPx = (size.minDimension * 0.5f - halfHaloStrokePx)
                    .coerceAtLeast(3.dp.toPx())
                val innerGapPx = (halfHaloStrokePx + 1.5.dp.toPx())
                    .coerceAtMost(outerReachPx * 0.5f)

                if (dualTone.halo.alpha > 0f) {
                    drawLine(
                        color = dualTone.halo,
                        start = Offset(cx - outerReachPx, cy),
                        end = Offset(cx - innerGapPx, cy),
                        strokeWidth = haloStrokeWidthPx,
                        cap = StrokeCap.Square,
                    )
                    drawLine(
                        color = dualTone.halo,
                        start = Offset(cx + innerGapPx, cy),
                        end = Offset(cx + outerReachPx, cy),
                        strokeWidth = haloStrokeWidthPx,
                        cap = StrokeCap.Square,
                    )
                    drawLine(
                        color = dualTone.halo,
                        start = Offset(cx, cy - outerReachPx),
                        end = Offset(cx, cy - innerGapPx),
                        strokeWidth = haloStrokeWidthPx,
                        cap = StrokeCap.Square,
                    )
                    drawLine(
                        color = dualTone.halo,
                        start = Offset(cx, cy + innerGapPx),
                        end = Offset(cx, cy + outerReachPx),
                        strokeWidth = haloStrokeWidthPx,
                        cap = StrokeCap.Square,
                    )
                }

                drawLine(
                    color = dualTone.stroke,
                    start = Offset(cx - outerReachPx, cy),
                    end = Offset(cx - innerGapPx, cy),
                    strokeWidth = strokeWidthPx,
                    cap = StrokeCap.Square,
                )
                drawLine(
                    color = dualTone.stroke,
                    start = Offset(cx + innerGapPx, cy),
                    end = Offset(cx + outerReachPx, cy),
                    strokeWidth = strokeWidthPx,
                    cap = StrokeCap.Square,
                )
                drawLine(
                    color = dualTone.stroke,
                    start = Offset(cx, cy - outerReachPx),
                    end = Offset(cx, cy - innerGapPx),
                    strokeWidth = strokeWidthPx,
                    cap = StrokeCap.Square,
                )
                drawLine(
                    color = dualTone.stroke,
                    start = Offset(cx, cy + innerGapPx),
                    end = Offset(cx, cy + outerReachPx),
                    strokeWidth = strokeWidthPx,
                    cap = StrokeCap.Square,
                )
            }
        }

        RadialHudCenterReticleStyle.SHARP_BUTTON_BORDER -> {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp)
                    .themedBorder(
                        color = lp.reticleHalo,
                        width = look.emphasisBorderWidth(2.dp),
                        shape = look.buttonShape,
                        allowOnTonal = true,
                    )
                    .testTag("world_mouselook_reticle"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .themedBorder(
                            color = cs.primary,
                            width = look.emphasisBorderWidth(1.5.dp),
                            shape = look.buttonShape,
                            allowOnTonal = true,
                        ),
                )
            }
        }

        RadialHudCenterReticleStyle.CIRCLE -> {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp)
                    .themedBorder(
                        color = lp.reticleHalo,
                        width = look.emphasisBorderWidth(2.dp),
                        shape = CircleShape,
                        allowOnTonal = true,
                    )
                    .testTag("world_mouselook_reticle"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .themedBorder(
                            color = cs.primary,
                            width = look.emphasisBorderWidth(1.5.dp),
                            shape = CircleShape,
                            allowOnTonal = true,
                        ),
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.MouselookRecaptureHint(
    visible: Boolean,
) {
    if (!visible) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
        paneContentAlignment = Alignment.Center,
        paneTestTag = "world_mouselook_recapture_hint_hinge_pane",
        modifier = Modifier.fillMaxSize(),
    ) { overlayMetrics ->
        val constrainedModifier = if (overlayMetrics.isConstrained) {
            Modifier
                .padding(horizontal = densitySpacing.screenPadding)
                .widthIn(max = (overlayMetrics.paneWidthDp - densitySpacing.screenPadding * 2).coerceAtLeast(0.dp))
        } else {
            Modifier
        }
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = look.badgeShape,
            containerColor = look.viewportOverlaySurface,
            contentColor = cs.onSurface,
            border = look.viewportOverlayBorder,
            useDefaultBorder = false,
            contentPadding = PaddingValues(
                horizontal = densitySpacing.screenPadding,
                vertical = densitySpacing.compactSpacing,
            ),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(top = densitySpacing.minTouchTarget + densitySpacing.sectionSpacing)
                .then(constrainedModifier)
                .testTag("world_mouselook_recapture_hint"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(R.string.world_mouselook_click_to_recapture),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurface,
            )
        }
    }
}

@Composable
internal fun RlvaVisionSphereOverlay(
    enabled: Boolean,
    state: RlvaVisionSphereState,
    cameraDistanceFlow: StateFlow<Float>,
    modifier: Modifier = Modifier,
    use3dDepthActive: Boolean = false,
    isMouselook: Boolean = false,
) {
    if (!enabled || !state.active || use3dDepthActive) return
    val cameraDistance by cameraDistanceFlow.collectAsStateWithLifecycle()
    val sphereAlpha = state.computeOverlayAlpha(cameraDistance, isMouselook = isMouselook)
    if (sphereAlpha <= 0f) return
    val clampedAlpha = sphereAlpha.coerceIn(0f, 1f)
    val tintColor = Color(
        red = state.tintRed.coerceIn(0f, 1f),
        green = state.tintGreen.coerceIn(0f, 1f),
        blue = state.tintBlue.coerceIn(0f, 1f),
    )
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("rlva_vision_sphere_overlay"),
    ) {
        when (state.mode) {
            2 -> {
                drawRect(
                    color = tintColor.copy(alpha = clampedAlpha),
                )
            }

            1 -> {
                val luma = (0.2126f * tintColor.red + 0.7152f * tintColor.green + 0.0722f * tintColor.blue).coerceIn(0f, 1f)
                val lumaTint = Color(
                    red = (tintColor.red + (luma - tintColor.red) * (1f - clampedAlpha)).coerceIn(0f, 1f),
                    green = (tintColor.green + (luma - tintColor.green) * (1f - clampedAlpha)).coerceIn(0f, 1f),
                    blue = (tintColor.blue + (luma - tintColor.blue) * (1f - clampedAlpha)).coerceIn(0f, 1f),
                )
                drawRect(
                    color = lumaTint.copy(alpha = clampedAlpha),
                )
            }

            else -> {
                drawRect(
                    color = tintColor.copy(alpha = clampedAlpha),
                )
            }
        }
    }
}

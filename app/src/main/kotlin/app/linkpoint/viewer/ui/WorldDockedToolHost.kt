package app.linkpoint.viewer.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactDockedScrollableBody
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedSheetDragHandle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.predictiveBackSheetPreview
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.sheetTopShapeFor
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun WorldScreenState.WorldDockedToolContent(
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    with(metrics) {
        if (dockedViewportHostActive) {
            val look = LocalLinkpointLook.current
            val peekHeightDp = DockedViewportDetentMath.heightForDetent(
                detent = DockedViewportDetent.PEEK,
                viewportHeight = viewportMaxHeight,
            )
            val expandedHeightDp = DockedViewportDetentMath.heightForDetent(
                detent = DockedViewportDetent.EXPANDED,
                viewportHeight = viewportMaxHeight,
            )
            val targetDetentHeight = DockedViewportDetentMath.heightForDetent(
                detent = dockedDetent,
                viewportHeight = viewportMaxHeight,
            )
            val dismissDragMinHeightDp = (peekHeightDp - DockedViewportDetentMath.DISMISS_DRAG_THRESHOLD_DP.dp)
                .coerceAtLeast(0.dp)
                .coerceAtMost(expandedHeightDp)
            val liveHeightDp = (targetDetentHeight - with(density) { dockedDragDeltaPx.toDp() })
                .coerceIn(dismissDragMinHeightDp, expandedHeightDp)
            val motion = rememberEffectiveLinkpointMotion()
            val animatedDockMaxHeight = if (motion.isMotionCollapsed) {
                targetDetentHeight
            } else {
                val animated by animateDpAsState(
                    targetValue = targetDetentHeight,
                    animationSpec = motion.settleSpec(),
                    label = "world_docked_host_height",
                )
                animated
            }
            val effectiveDockMaxHeight = resolveEffectiveDockMaxHeight(
                activeTool = activeTool,
                dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                placesDestinationsExpanded = placesDestinationsExpanded,
                isDockedDragging = isDockedDragging,
                dockedDetent = dockedDetent,
                dockedHostMaxHeightDp = dockedHostLayout.maxHeightDp,
                viewportMaxHeight = viewportMaxHeight,
                expandedHeightDp = expandedHeightDp,
                liveHeightDp = liveHeightDp,
                animatedDockMaxHeight = animatedDockMaxHeight,
            )
            val dockedPeekCollapsed = if (!dockedTrailingDrawerActive && isDockedDragging) {
                liveHeightDp <= peekHeightDp + 16.dp
            } else {
                dockedDetent == DockedViewportDetent.PEEK
            }

            fun applyDockedDetent(next: DockedViewportDetent) {
                if (next != dockedDetent) {
                    performHaptic(HapticEffect.SLIDER_STEP)
                }
                dockedDetent = next
                if (next != DockedViewportDetent.PEEK) {
                    lastNonPeekDetent = next
                }
            }

            fun dismissDockedTool(): Boolean {
                if (camControlsExpanded) {
                    performHaptic(HapticEffect.SLIDER_STEP)
                    camControlsExpanded = false
                    return true
                }
                if (activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT) {
                    if (!canDismissActiveDockedTool()) {
                        return false
                    }
                    performHaptic(HapticEffect.SLIDER_STEP)
                    activeTool = ActiveWorldTool.NONE
                    return true
                }
                return false
            }

            fun toggleDockedPeek() {
                applyDockedDetent(
                    DockedViewportDetentMath.togglePeek(
                        current = dockedDetent,
                        lastNonPeekDetent = lastNonPeekDetent,
                    ),
                )
            }

            WorldDockedViewportHostFrame(
                dockedDetent = dockedDetent,
                viewportMaxHeight = viewportMaxHeight,
                effectiveDockMaxHeight = effectiveDockMaxHeight,
                dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                isDockedDragging = isDockedDragging,
                dockedDragDeltaPx = dockedDragDeltaPx,
                onDockedDragDeltaChange = { delta -> dockedDragDeltaPx += delta },
                onDockedDragStarted = {
                    isDockedDragging = true
                    dockedDragDeltaPx = 0f
                },
                onDockedDragEnded = {
                    isDockedDragging = false
                    dockedDragDeltaPx = 0f
                },
                onApplyDetent = ::applyDockedDetent,
                onDismissDockedTool = { dismissDockedTool() },
                accentColor = worldDockedToolAccentColor(
                    activeTool = activeTool,
                    camControlsExpanded = camControlsExpanded,
                    colorScheme = cs,
                ),
                onAttemptDismissDockedTool = ::dismissDockedTool,
                backPreviewProgress = worldBackPreviewState.progress,
                reducedMotion = worldReducedMotion,
                scrollableBody = !camControlsExpanded && activeTool == ActiveWorldTool.TERRAIN_SCULPT,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_active_tool_sheet"),
                ) {
                    val dockedStudioSheetSpec = if (
                        !camControlsExpanded &&
                        activeTool.dockedWidthTier == DockedToolHostWidthTier.CREATIVE_STUDIO
                    ) {
                        resolveAdaptiveSheetSpec(
                            windowWidthDp = maxWidth,
                            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                            windowHeightDp = viewportMaxHeight,
                            safePaneWidthDp = dockedHostLayout.widthDp,
                        )
                    } else {
                        LocalAdaptiveSheetSpec.current
                    }
                    CompositionLocalProvider(
                        LocalPanelHeaderFocusRequester provides activeDrawerFocusRequester,
                        LocalDockedToolDismissGuardRegistrar provides ::registerDockedToolDismissGuard,
                        LocalAdaptiveSheetSpec provides dockedStudioSheetSpec,
                    ) {
                        when {
                            camControlsExpanded -> {
                                val camSheetTitle = stringResource(R.string.world_cam_sheet_title)
                                ThemedToolPanel(
                                    title = camSheetTitle,
                                    subtitle = stringResource(camMode.labelRes()),
                                    accentColor = cs.primary,
                                    onClose = { camControlsExpanded = false },
                                    playCloseSound = false,
                                    closeTestTag = "world_cam_sheet_close",
                                    closeContentDescription = stringResource(
                                        R.string.world_cam_sheet_close_cd,
                                    ),
                                    showBody = !dockedPeekCollapsed,
                                    headerActions = {
                                        ThemedButton(
                                            onClick = {
                                                performHaptic(HapticEffect.CHIP_TAP)
                                                renderer.cameraRig.resetToDefault(
                                                    host.session.bodyYawRadians,
                                                )
                                            },
                                            variant = ThemedButtonVariant.TEXT,
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("world_cam_reset_default"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.Restart,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                            Text(stringResource(R.string.camera_snap_reset_default))
                                        }
                                        ThemedToolPanelCollapseButton(
                                            collapsed = dockedPeekCollapsed,
                                            onToggle = ::toggleDockedPeek,
                                            testTag = "world_cam_collapse_toggle",
                                        )
                                    },
                                    scrollableBody = true,
                                    embeddedInSheet = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics { paneTitle = camSheetTitle }
                                        .testTag("world_cam_bottom_sheet"),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("world_camera_controls_panel"),
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    ) {
                                        WorldCameraControlsSheetContent(
                                            host = host,
                                            renderer = renderer,
                                            camMode = camMode,
                                            savedCameraBookmarks = savedCameraBookmarks,
                                            savedCustomSnap = savedCustomSnap,
                                            onSavedCustomSnapChange = { savedCustomSnap = it },
                                            pitchUpInteraction = pitchUpInteraction,
                                            pitchDownInteraction = pitchDownInteraction,
                                            zoomOutInteraction = zoomOutInteraction,
                                            zoomInInteraction = zoomInInteraction,
                                            localHoverHeight = localHoverHeight,
                                            inlineCamGfxOverlayVisible = hudVisibility.showInlineCamGfxOverlay,
                                            onInlineCamGfxOverlayVisibleChange = host::setHudInlineCamGfxOverlayVisible,
                                        )
                                    }
                                }
                            }

                            activeTool == ActiveWorldTool.QUICK_PREFS -> QuickPrefsDrawer(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                hasGyroSensor = gyroController.hasRotationSensor,
                                stereoEnabled = stereoEnabled,
                                onRecenterGyro = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    gyroController.recenter()
                                },
                                onOpenHudLayoutSettings = {
                                    activeTool = ActiveWorldTool.NONE
                                    onOpenHudLayoutSettings()
                                },
                                onOpenAvatarRenderSettings = {
                                    activeTool = ActiveWorldTool.NONE
                                    onOpenMoreDestination(MoreScreen.AVATAR_RENDER_SETTINGS.name)
                                },
                                onEdit2dHudLayout = {
                                    activeTool = ActiveWorldTool.NONE
                                    enterHud2dEditLayoutMode()
                                },
                                showPhoneClock = !isTabletViewport,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.AO -> WorldAoDrawer(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.ANIMATION_EXPLORER -> AnimationExplorerPanel(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.PHOTOTOOLS -> WorldPhototoolsDrawer(
                                onOpenVisualLens = {
                                    activeTool = ActiveWorldTool.NONE
                                    visualLensTarget = VisualLensSessionTarget.ViewportLens
                                },
                                onHideHud = {
                                    activeTool = ActiveWorldTool.NONE
                                    onToggleZen()
                                },
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.EEP_EDITOR -> EepEditorDialog(
                                host = host,
                                onDismiss = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.POSER -> PoserDrawer(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                selectedGroupOverride = poserSelectedGroup,
                                onSelectGroupOverride = { poserSelectedGroup = it },
                                selectedBoneOverride = poserSelectedBone,
                                onSelectBoneOverride = { poserSelectedBone = it },
                                ikModeOverride = poserIkMode,
                                onIkModeChangeOverride = { poserIkMode = it },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.PLACES -> PlacesDrawer(
                                host = host,
                                onDismiss = {
                                    activeTool = ActiveWorldTool.NONE
                                    host.closePlacesDrawer()
                                },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                onDestinationsExpandedChanged = { placesDestinationsExpanded = it },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.BODY_SHAPE -> BodyShapeStudioSheet(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.OUTFITS -> OutfitLookbookSheet(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                onCaptureViewportBitmap = {
                                    surfaceViewRef?.let { sv ->
                                        SnapshotCapture.captureSurfaceBitmap(
                                            surfaceView = sv,
                                            capturePolicy = PixelCopyCapturePolicy.FixedMaxLongEdge(
                                                maxOf(
                                                    OutfitLookbookStore.MAX_THUMB_WIDTH,
                                                    OutfitLookbookStore.MAX_THUMB_HEIGHT,
                                                ),
                                            ),
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.BUILD_STUDIO -> {
                                val targetHit = buildStudioTarget?.first
                                val initialTab = buildStudioTarget?.second ?: BuildStudioTab.CREATE
                                BuildStudioSheet(
                                    host = host,
                                    selectedObject = targetHit?.obj,
                                    initialFaceIndex = targetHit?.faceIndex ?: -1,
                                    initialTab = initialTab,
                                    multiSelectEnabled = buildMultiSelectMode,
                                    selectedLocalIds = buildMultiSelectedIds,
                                    editLinkedEnabled = buildEditLinkedMode,
                                    onToggleMultiSelect = { enabled ->
                                        buildMultiSelectMode = enabled
                                        if (enabled) {
                                            buildEditLinkedMode = false
                                            val currentObj = buildStudioTarget?.first?.obj
                                            if (currentObj != null) {
                                                val rootObj = host.session.scene.linksetRoot(currentObj)
                                                if (rootObj != null && rootObj.localId != currentObj.localId) {
                                                    selectBuildStudioObject(rootObj)
                                                }
                                            }
                                            if (buildMultiSelectedIds.isEmpty()) {
                                                buildStudioTarget?.first?.obj?.localId?.let {
                                                    buildMultiSelectedIds = listOf(it)
                                                }
                                            }
                                        }
                                    },
                                    onToggleEditLinked = { enabled ->
                                        buildEditLinkedMode = enabled
                                        if (enabled) {
                                            buildMultiSelectMode = false
                                            buildBoxSelectMode = false
                                            buildMarqueeRect = null
                                            buildCopySelectionMode = false
                                        } else {
                                            val currentObj = buildStudioTarget?.first?.obj
                                            if (currentObj != null) {
                                                val rootObj = host.session.scene.linksetRoot(currentObj)
                                                if (rootObj != null && rootObj.localId != currentObj.localId) {
                                                    selectBuildStudioObject(rootObj)
                                                }
                                            }
                                        }
                                    },
                                    selectionModes = BuildStudioSelectionModes(
                                        boxSelectEnabled = buildBoxSelectMode,
                                        onToggleBoxSelect = { enabled ->
                                            buildBoxSelectMode = enabled
                                            if (enabled) {
                                                buildEditLinkedMode = false
                                                buildCopySelectionMode = false
                                                val currentObj = buildStudioTarget?.first?.obj
                                                if (currentObj != null) {
                                                    val rootObj = host.session.scene.linksetRoot(currentObj)
                                                    if (rootObj != null && rootObj.localId != currentObj.localId) {
                                                        selectBuildStudioObject(rootObj)
                                                    }
                                                }
                                            } else {
                                                buildMarqueeRect = null
                                            }
                                        },
                                        copySelectionEnabled = buildCopySelectionMode,
                                        copySelectionKeepTool = buildCopySelectionKeepTool,
                                        copySelectionCenterCopy = buildCopySelectionCenterCopy,
                                        copySelectionRotateCopy = buildCopySelectionRotateCopy,
                                        onToggleCopySelection = { enabled ->
                                            buildCopySelectionMode = enabled
                                            if (enabled) {
                                                buildEditLinkedMode = false
                                                buildBoxSelectMode = false
                                                buildMarqueeRect = null
                                            }
                                        },
                                        onToggleCopySelectionKeepTool = { buildCopySelectionKeepTool = it },
                                        onToggleCopySelectionCenterCopy = { buildCopySelectionCenterCopy = it },
                                        onToggleCopySelectionRotateCopy = { buildCopySelectionRotateCopy = it },
                                    ),
                                    onSelectObject = { nextObj ->
                                        selectBuildStudioObject(nextObj)
                                    },
                                    onSelectTab = { nextTab ->
                                        buildStudioTarget =
                                            buildStudioTarget?.let { it.first to nextTab }
                                                ?: (null to nextTab)
                                    },
                                    onLinkSelected = {
                                        val distinct = buildMultiSelectedIds.distinct()
                                        if (distinct.size >= 2) {
                                            buildMultiSelectedIds = listOf(distinct.last())
                                        }
                                    },
                                    onClearMultiSelect = {
                                        buildMultiSelectedIds = targetHit?.obj?.localId?.let { listOf(it) } ?: emptyList()
                                    },
                                    onClose = { closeBuildStudioTool() },
                                    externalBatchPositionHistory = buildBatchPositionHistory,
                                    externalTransformSyncRevision = buildExternalTransformSyncRevision,
                                    embeddedInSheet = true,
                                    collapsedOverride = dockedPeekCollapsed,
                                    onToggleCollapsedOverride = ::toggleDockedPeek,
                                    onCaptureViewportBitmap = {
                                        surfaceViewRef?.let { sv ->
                                            SnapshotCapture.captureSurfaceBitmap(
                                                surfaceView = sv,
                                                capturePolicy = PixelCopyCapturePolicy.TierAwareViewport(
                                                    deviceTier = host.deviceTierState.value,
                                                    batterySaverEnabled = effectiveBatterySaver,
                                                    thermalProtectionActive = thermalProtectionActive,
                                                ),
                                            )
                                        }
                                    },
                                    onStartFaceDropper = {
                                        if (!buildFaceDropperActive) {
                                            buildFaceDropperPreviousDetent = dockedDetent
                                            buildFaceDropperSwatchSession = host.liveBuildStudioSwatches()
                                            buildFaceDropperActive = true
                                            applyDockedDetent(DockedViewportDetent.PEEK)
                                        }
                                    },
                                    externalStatusBanner = buildFaceDropperStatus,
                                    onUpdateArrayGhostPreview = { renderer.arrayGhostPreview = it },
                                    onUpdateSitTargetGhostPreview = { renderer.sitTargetGhostPreview = it },
                                    onUpdateParticlePreview = { renderer.particlePreviewOverride = it },
                                    onUpdateSoundAudition = { host.soundController.setBuildSoundAudition(it) },
                                    onUpdateSoundRadiusPreview = { buildSoundRadiusPreview = it },
                                    selectedReferenceLocalId = buildReferenceLocalId,
                                    onSelectReferenceLocalId = { buildReferenceLocalId = it },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            activeTool == ActiveWorldTool.ATTACHMENT_FITTER -> WorldDockedAttachmentFitterContent()

                            activeTool == ActiveWorldTool.TERRAIN_SCULPT -> WorldTerrainSculptDockedPanelHost(modifier = Modifier.fillMaxWidth())

                            activeTool == ActiveWorldTool.SCRIPT_DEBUG -> WorldDockedScriptDebugContent(
                                dockedPeekCollapsed = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                            )

                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

private fun WorldScreenState.closeBuildStudioTool() {
    renderer.arrayGhostPreview = null
    renderer.sitTargetGhostPreview = null
    renderer.particlePreviewOverride = null
    host.soundController.clearBuildSoundAudition()
    buildSoundRadiusPreview = null
    activeTool = ActiveWorldTool.NONE
    buildStudioTarget = null
    buildMultiSelectMode = false
    buildMultiSelectedIds = emptyList()
    buildReferenceLocalId = null
    buildEditLinkedMode = false
    buildBoxSelectMode = false
    buildMarqueeRect = null
    buildCopySelectionMode = false
    buildFaceDropperActive = false
    buildFaceDropperSwatchSession = null
    buildFaceDropperPreviousDetent = null
}

internal fun worldDockedToolAccentColor(
    activeTool: ActiveWorldTool,
    camControlsExpanded: Boolean,
    colorScheme: ColorScheme,
): Color = if (!camControlsExpanded && (activeTool == ActiveWorldTool.PHOTOTOOLS || activeTool == ActiveWorldTool.POSER)) {
    colorScheme.secondary
} else {
    colorScheme.primary
}

internal fun worldDockedViewportHostShapeFor(
    pack: LayoutPack,
    panelShape: Shape,
    dockedTrailingDrawerActive: Boolean,
): Shape = if (dockedTrailingDrawerActive) panelShape else sheetTopShapeFor(pack)

@Composable
internal fun WorldDockedViewportHostFrame(
    dockedDetent: DockedViewportDetent,
    viewportMaxHeight: Dp,
    effectiveDockMaxHeight: Dp,
    dockedTrailingDrawerActive: Boolean,
    isDockedDragging: Boolean,
    dockedDragDeltaPx: Float,
    onDockedDragDeltaChange: (Float) -> Unit,
    onDockedDragStarted: () -> Unit,
    onDockedDragEnded: () -> Unit,
    onApplyDetent: (DockedViewportDetent) -> Unit,
    onDismissDockedTool: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onAttemptDismissDockedTool: (() -> Boolean)? = null,
    backPreviewProgress: Float = 0f,
    reducedMotion: Boolean = false,
    scrollableBody: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val currentDetent by rememberUpdatedState(dockedDetent)
    val activeDragDeltaPx = remember { floatArrayOf(dockedDragDeltaPx) }
    val currentOnApplyDetent by rememberUpdatedState(onApplyDetent)
    val currentOnDismissDockedTool by rememberUpdatedState(onDismissDockedTool)
    val currentOnAttemptDismissDockedTool by rememberUpdatedState(onAttemptDismissDockedTool)
    val dragHandleCd = stringResource(R.string.world_tool_dock_drag_handle_cd)
    val detentStateLabel = when (dockedDetent) {
        DockedViewportDetent.PEEK -> stringResource(R.string.world_tool_dock_detent_peek)
        DockedViewportDetent.COMPACT -> stringResource(R.string.world_tool_dock_detent_compact)
        DockedViewportDetent.EXPANDED -> stringResource(R.string.world_tool_dock_detent_expanded)
    }
    val dragState = rememberDraggableState { delta ->
        activeDragDeltaPx[0] += delta
        onDockedDragDeltaChange(delta)
    }
    val selectSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val closeSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_close)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = closeSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = {
                val attempt = currentOnAttemptDismissDockedTool
                if (attempt != null) {
                    val _ = attempt()
                } else {
                    currentOnDismissDockedTool()
                }
            },
        ),
    )

    val clampedDockMaxHeight = if (viewportMaxHeight > 0.dp) {
        effectiveDockMaxHeight.coerceAtMost(viewportMaxHeight)
    } else {
        effectiveDockMaxHeight
    }

    ThemedDockedSheetSurface(
        accentColor = accentColor,
        paneTitleText = dragHandleCd,
        showDragHandle = false,
        applyNavigationBarsPadding = true,
        applyImePadding = true,
        shape = worldDockedViewportHostShapeFor(
            pack = pack,
            panelShape = look.panelShape,
            dockedTrailingDrawerActive = dockedTrailingDrawerActive,
        ),
        modifier = modifier
            .fillMaxWidth()
            .consumeUnconsumedScrollEvents()
            .predictiveBackSheetPreview(
                progress = backPreviewProgress,
                reducedMotion = reducedMotion,
            )
            .testTag("world_docked_tool_host"),
        contentModifier = Modifier.heightIn(max = clampedDockMaxHeight),
        dragHandle = if (dockedTrailingDrawerActive) {
            null
        } else {
            { handleStyle, defaultHandleColor ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            role = Role.Button,
                            onClickLabel = dragHandleCd,
                        ) {
                            currentOnApplyDetent(DockedViewportDetentMath.nextCycleDetent(currentDetent))
                        }
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = dragState,
                            onDragStarted = {
                                activeDragDeltaPx[0] = 0f
                                onDockedDragStarted()
                            },
                            onDragStopped = { velocity ->
                                val dragDeltaDp = with(density) { activeDragDeltaPx[0].toDp() }
                                activeDragDeltaPx[0] = 0f
                                onDockedDragEnded()
                                when (
                                    val outcome = DockedViewportDetentMath.resolveDragOutcome(
                                        startDetent = currentDetent,
                                        dragDeltaDp = dragDeltaDp,
                                        velocityPxPerSec = velocity,
                                        viewportHeight = viewportMaxHeight,
                                    )
                                ) {
                                    DockedViewportDragOutcome.Dismiss -> {
                                        val attempt = currentOnAttemptDismissDockedTool
                                        if (attempt != null) {
                                            if (!attempt()) {
                                                currentOnApplyDetent(currentDetent)
                                            }
                                        } else {
                                            currentOnDismissDockedTool()
                                        }
                                    }

                                    is DockedViewportDragOutcome.Snap -> currentOnApplyDetent(outcome.detent)
                                }
                            },
                        )
                        .semantics {
                            contentDescription = dragHandleCd
                            stateDescription = detentStateLabel
                        }
                        .testTag("world_docked_drag_handle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        ThemedSheetDragHandle(
                            style = handleStyle,
                            color = if (isDockedDragging) cs.primary else defaultHandleColor,
                            secondaryColor = cs.secondary,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = LocalLinkpointDensity.current.microSpacing),
                        ) {
                            for (detent in DockedViewportDetent.entries) {
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .background(
                                            if (detent == dockedDetent) {
                                                cs.primary
                                            } else {
                                                cs.themedSurfaceTint(cs.outline, alpha = 0.4f, opaqueFallback = cs.outlineVariant)
                                            },
                                            look.badgeShape,
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        },
        content = { CompactDockedScrollableBody(scrollable = scrollableBody, content = content) },
    )
}

private fun resolveEffectiveDockMaxHeight(
    activeTool: ActiveWorldTool,
    dockedTrailingDrawerActive: Boolean,
    placesDestinationsExpanded: Boolean,
    isDockedDragging: Boolean,
    dockedDetent: DockedViewportDetent,
    dockedHostMaxHeightDp: Dp,
    viewportMaxHeight: Dp,
    expandedHeightDp: Dp,
    liveHeightDp: Dp,
    animatedDockMaxHeight: Dp,
): Dp = when {
    dockedTrailingDrawerActive -> dockedHostMaxHeightDp

    activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded -> dockedHostMaxHeightDp

    activeTool == ActiveWorldTool.ATTACHMENT_FITTER && !isDockedDragging && dockedDetent == DockedViewportDetent.COMPACT ->
        (viewportMaxHeight * 0.40f).coerceIn(DockedViewportDetentMath.MIN_COMPACT_HEIGHT_DP.dp, expandedHeightDp)

    isDockedDragging -> liveHeightDp

    else -> animatedDockMaxHeight
}

@Composable
private fun WorldScreenState.WorldDockedScriptDebugContent(
    dockedPeekCollapsed: Boolean,
    onToggleCollapsedOverride: () -> Unit,
) {
    WorldScriptDebugSheetHost(
        host = host,
        selectedObjectId = selectedScriptDebugObjectId,
        onSelectObjectTab = { nextId ->
            selectedScriptDebugObjectId = nextId
            host.session.markScriptDebugRead(nextId)
        },
        onInspectSceneObject = { obj ->
            selectBuildStudioObject(obj, tab = BuildStudioTab.CONTENTS)
            openTool(ActiveWorldTool.BUILD_STUDIO)
        },
        onClose = { activeTool = ActiveWorldTool.NONE },
        collapsedOverride = dockedPeekCollapsed,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun WorldScreenState.WorldDockedAttachmentFitterContent() {
    val onClose = {
        activeTool = ActiveWorldTool.NONE
        attachmentFitterLocalId = null
    }
    val onOpenBuildStudio: (Long) -> Unit = { id ->
        activeTool = ActiveWorldTool.NONE
        attachmentFitterLocalId = null
        host.requestBuildStudioEdit(id, BuildStudioTab.OBJECT)
    }
    val liveAttachment = attachmentFitterLocalId?.let { host.session.scene.get(it) }
    if (liveAttachment == null) {
        onClose()
        return
    }
    val propsMap by host.session.objectProperties.collectAsStateWithLifecycle()
    val poseStandState by host.poseStandState.collectAsStateWithLifecycle()
    val selfObj = host.session.selfId?.let { host.session.scene.findByFullId(it) }
    val pairedPointId = app.linkpoint.core.scene.AttachmentSymmetry.pairedPointOf(liveAttachment.attachmentPoint)
    val pairedAttachment = if (pairedPointId != null && selfObj != null) {
        host.session.scene.snapshot().firstOrNull { obj ->
            obj.parentId == selfObj.localId && obj.attachmentPoint == pairedPointId
        }
    } else {
        null
    }
    val inspectInfo = liveAttachment.fullId?.let { propsMap[it] }
    val pairedInspectInfo = pairedAttachment?.fullId?.let { propsMap[it] }
    val attachmentName = inspectInfo?.name?.takeIf { it.isNotBlank() }
        ?: app.linkpoint.core.model.AttachmentPoints.nameOf(liveAttachment.attachmentPoint)
    val liveBackend = remember(host.session) {
        LiveSessionBuildBackend(
            session = host.session,
            disconnectedMessage = "Connect to a region to adjust attachments.",
        )
    }
    AttachmentFitterStudioSheet(
        backend = liveBackend,
        attachment = liveAttachment,
        attachmentName = attachmentName,
        inspectInfo = inspectInfo,
        pairedAttachment = pairedAttachment,
        pairedInspectInfo = pairedInspectInfo,
        rlvaEngine = host.session.rlva,
        presetStore = host.attachmentFitPresetStore,
        avatarPosition = selfObj?.position ?: app.linkpoint.core.scene.Vec3.ZERO,
        avatarYawRadians = host.session.bodyYawRadians,
        poseFrozen = poseStandState.active,
        onTogglePoseFrozen = { enabled -> host.setPoseStandEnabled(enabled) },
        onApplyCameraFraming = { framing ->
            renderer.cameraRig.focusOn(framing.focusTarget, focusDistance = framing.focusDistance)
            renderer.cameraRig.yaw = framing.yawRadians
            renderer.cameraRig.pitch = framing.pitchRadians
        },
        onCopyMirroredTransform = { copied ->
            host.buildTransformClipboard.value = copied
        },
        onOpenBuildStudio = onOpenBuildStudio,
        onClose = onClose,
        modifier = Modifier.fillMaxWidth(),
    )
}

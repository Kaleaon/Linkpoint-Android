package app.linkpoint.viewer.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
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
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.CompactDockedScrollableBody
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedSheetDragHandle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.predictiveBackSheetPreview
import app.linkpoint.viewer.ui.components.sheetTopShapeFor
import app.linkpoint.viewer.ui.lens.VisualLensHost
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

@Composable
internal fun WorldScreenState.WorldHudBottomControlsOverlay(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    with(boxScope) {
        with(metrics) {
            // Slot 4 (Bottom Thumb-Zone): Configurable Movement Pad + opposing compact Cam/Fly cluster
            val keypadActive = LocalKeypadMode.current.isKeypadActive
            val showMovementPadForMode = shouldShowWorldMovementPadOverlay(
                showMovementPadSetting = hudVisibility.showMovementPad,
                keypadActive = keypadActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
            )
            val reserveMovementPadCluster = shouldReserveMovementPadCluster(
                showMovementPadSetting = hudVisibility.showMovementPad,
                keypadActive = keypadActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
            )
            val movementPadVisible = !zenMode && !imeVisible && showMovementPadForMode
            val actionClusterVisible = !zenMode && !imeVisible && hudVisibility.showActionCluster
            if (!movementPadVisible || !actionClusterVisible) {
                LaunchedEffect(movementPadVisible, actionClusterVisible) {
                    if (!movementPadVisible) {
                        movementPadWidthPx = 0
                        movementPadHeightPx = 0
                    }
                    if (!actionClusterVisible) {
                        actionClusterWidthPx = 0
                        actionClusterHeightPx = 0
                    }
                }
            }
            if (!zenMode && !imeVisible) {
                if (isOneHandedActive) {
                    val activeEdgeAlignment = bottomSlots.physicalMovementPadAlignment
                    val activeHorizontalAlignment = bottomSlots.physicalMovementPadHorizontalAlignment
                    val edgePadding = LocalLinkpointDensity.current.screenPadding + extraHudPadH
                    val solvedOuterWidth = oneHandedLayout?.outerStackWidthDp?.dp
                    val solvedActionMaxHeight = oneHandedLayout?.actionClusterBounds?.height?.dp
                    Column(
                        modifier = Modifier
                            .align(activeEdgeAlignment)
                            .absolutePadding(
                                left = edgePadding,
                                right = if (effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB) {
                                    maxOf(edgePadding, trailingDrawerClearance)
                                } else {
                                    edgePadding
                                },
                                top = LocalLinkpointDensity.current.cardPadding,
                                bottom = hudBottomClearance,
                            )
                            .then(
                                if (solvedOuterWidth != null) {
                                    Modifier.widthIn(max = solvedOuterWidth)
                                } else {
                                    Modifier
                                },
                            )
                            .testTag("world_one_handed_thumb_stack"),
                        horizontalAlignment = activeHorizontalAlignment,
                        verticalArrangement = Arrangement.spacedBy(HUD_SLOT_VERTICAL_GUTTER),
                    ) {
                        if (hudVisibility.showActionCluster) {
                            Box(
                                modifier = Modifier
                                    .then(
                                        if (solvedActionMaxHeight != null) {
                                            Modifier
                                                .heightIn(max = solvedActionMaxHeight)
                                                .verticalScroll(rememberScrollState())
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .testTag("world_one_handed_action_cluster_scroll"),
                            ) {
                                WorldHudActionClusterContent(metrics)
                            }
                        }
                        if (showMovementPadForMode) {
                            WorldHudMovementPadContent(metrics)
                        }
                    }
                } else {
                    if (reserveMovementPadCluster) {
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.MOVEMENT_PAD,
                            editMode = hud2dEditLayoutMode,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = hudOverlayLayout,
                            thumbstickPlacement = thumbstickPlacement,
                            protectedTopEndBounds = protectedTopEndBounds,
                            defaultAlignment = bottomSlots.movementPadAlignment,
                            defaultModeModifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding + extraHudPadH,
                                end = if (bottomSlots.movementPadHorizontalAlignment == Alignment.End) {
                                    maxOf(LocalLinkpointDensity.current.screenPadding + extraHudPadH, trailingDrawerClearance)
                                } else {
                                    LocalLinkpointDensity.current.screenPadding + extraHudPadH
                                },
                                top = LocalLinkpointDensity.current.cardPadding,
                                bottom = hudBottomClearance,
                            ),
                            trailingDrawerClearanceDp = trailingDrawerClearance,
                            imeBottomInsetDp = metrics.imeBottomInsetDp,
                            resolvedBoundsOverride = resolved2dClusterPlacements[Hud2dClusterId.MOVEMENT_PAD]?.bounds,
                            resolvedSnappedPositionOverride = resolved2dClusterPlacements[Hud2dClusterId.MOVEMENT_PAD]?.snappedPosition,
                            dragPreviewContext = metrics.hud2dDragPreviewContext,
                            onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(Hud2dClusterId.MOVEMENT_PAD, wDp, hDp) },
                            onCommitPosition = { id, pos ->
                                host.setHud2dClusterPosition(
                                    clusterId = id,
                                    position = pos,
                                    orientation = Hud2dLayoutOrientation.fromViewport(maxWidth.value, maxHeight.value),
                                )
                            },
                            onResetClusterPosition = { id ->
                                host.clearHud2dClusterPosition(
                                    clusterId = id,
                                    orientation = Hud2dLayoutOrientation.fromViewport(maxWidth.value, maxHeight.value),
                                )
                            },
                            onDragGuideChange = { active2dDragGuide = it },
                        ) {
                            if (showMovementPadForMode) {
                                WorldHudMovementPadContent(metrics)
                            } else {
                                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.MOVEMENT_PAD)
                            }
                        }
                    }

                    // Opposing bottom-corner clean cluster: Fly + Cam bottom-sheet trigger (+ Up/Down only while flying, HUD only when worn)
                    if (hudVisibility.showActionCluster || hud2dEditLayoutMode) {
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.ACTION_CLUSTER,
                            editMode = hud2dEditLayoutMode,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = hudOverlayLayout,
                            thumbstickPlacement = thumbstickPlacement,
                            protectedTopEndBounds = protectedTopEndBounds,
                            defaultAlignment = bottomSlots.camFlyAlignment,
                            defaultModeModifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding + extraHudPadH,
                                end = if (bottomSlots.camFlyHorizontalAlignment == Alignment.End) {
                                    maxOf(LocalLinkpointDensity.current.screenPadding + extraHudPadH, trailingDrawerClearance)
                                } else {
                                    LocalLinkpointDensity.current.screenPadding + extraHudPadH
                                },
                                top = LocalLinkpointDensity.current.cardPadding,
                                bottom = hudBottomClearance,
                            ),
                            trailingDrawerClearanceDp = trailingDrawerClearance,
                            imeBottomInsetDp = metrics.imeBottomInsetDp,
                            resolvedBoundsOverride = resolved2dClusterPlacements[Hud2dClusterId.ACTION_CLUSTER]?.bounds,
                            resolvedSnappedPositionOverride = resolved2dClusterPlacements[Hud2dClusterId.ACTION_CLUSTER]?.snappedPosition,
                            dragPreviewContext = metrics.hud2dDragPreviewContext,
                            onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(Hud2dClusterId.ACTION_CLUSTER, wDp, hDp) },
                            onCommitPosition = { id, pos ->
                                host.setHud2dClusterPosition(
                                    clusterId = id,
                                    position = pos,
                                    orientation = Hud2dLayoutOrientation.fromViewport(maxWidth.value, maxHeight.value),
                                )
                            },
                            onResetClusterPosition = { id ->
                                host.clearHud2dClusterPosition(
                                    clusterId = id,
                                    orientation = Hud2dLayoutOrientation.fromViewport(maxWidth.value, maxHeight.value),
                                )
                            },
                            onDragGuideChange = { active2dDragGuide = it },
                        ) {
                            if (hudVisibility.showActionCluster) {
                                WorldHudActionClusterContent(metrics)
                            } else {
                                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.ACTION_CLUSTER)
                            }
                        }
                    }
                }
            }

            val resolvedInlineLayout = inlineSubViewLayout ?: run {
                val baseInlineBottomPadding = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = showMovementPadForMode,
                    showActionCluster = hudVisibility.showActionCluster,
                    hudOverlayLayout = hudOverlayLayout,
                    isNarrowActionStack = isNarrowActionStack,
                    useDpad = movementControlStyle == MovementControlStyle.DPAD,
                    autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
                    movementPadRevealed = movementPadRevealed,
                    joystickDiameter = joystickDiameter,
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    isCompactPhone = isCompactPhone,
                    imeVisible = imeVisible,
                    isSeated = isSeated,
                    isGroundSitting = isGroundSitting,
                    isFlying = isFlying,
                    hasWornHud = displayedHud != null && rlvaCanShowHud,
                    hudAdjustActive = hudEditLayoutMode,
                    actionChipMinHeight = actionChipMinHeight,
                    hudBottomClearance = bottomCenterClearance,
                    measuredMovementPadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else Dp.Unspecified,
                    measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
                    measuredActionClusterWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else Dp.Unspecified,
                    measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
                    extraHudPadH = extraHudPadH,
                    trailingDrawerClearance = trailingDrawerClearance,
                    centerBandWidth = WORLD_INLINE_STRIP_MAX_WIDTH,
                    isOneHandedActive = isOneHandedActive,
                    measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
                )
                val maxSafeInlineBottomPadding = (maxHeight - 120.dp).coerceAtLeast(0.dp)
                val measuredMacroStripHeightDp = if (macroStripHeightPx > 0) {
                    with(density) { macroStripHeightPx.toDp() }
                } else {
                    Dp.Unspecified
                }
                val effectiveMacroStripHeightDp = resolveWorldInlineMacroStripHeightDp(
                    measuredMacroStripHeightDp = measuredMacroStripHeightDp,
                    macroStripScale = hudOverlayLayout.macroStripScale,
                )
                val inlineBottomPadding = resolveWorldInlineSubViewBottomPadding(
                    baseBottomCenterPadding = baseInlineBottomPadding,
                    isSeated = isSeated,
                    hudMacroStripVisible = showMacroStrip,
                    macroStripBottomPadding = bottomCenterBandBottomPadding,
                    macroStripHeight = effectiveMacroStripHeightDp,
                ).coerceAtMost(maxSafeInlineBottomPadding)
                val effectiveInlineTopClearance = resolveWorldInlineTopClearance(
                    hudTopClearance = hudTopClearance,
                    minimapTopClearance = minimapClearance.minimapTopClearance,
                    activeTopBannerHeightDp = activeTopBannerHeightDp,
                    minimapVisible = miniMapState.visible,
                    minimapHeightDp = minimapClearance.minimapBudget.totalHeightDp,
                )
                val availableInlineVerticalClearance = computeWorldInlineAvailableVerticalClearance(
                    viewportHeightDp = maxHeight,
                    topClearanceDp = effectiveInlineTopClearance,
                    inlineBottomPaddingDp = inlineBottomPadding,
                )
                val hasInlineVerticalClearance = hasWorldInlineOverlayVerticalClearance(
                    availableVerticalClearanceDp = availableInlineVerticalClearance,
                )
                val gfxStripMode = resolveWorldInlineGfxStripMode(
                    availableVerticalClearanceDp = availableInlineVerticalClearance,
                )
                val visible = !(maxWidth < 340.dp && maxHeight < 420.dp) &&
                    shouldShowWorldInlineSubViewOverlay(
                        showInlineCamGfxOverlay = hudVisibility.showInlineCamGfxOverlay,
                        zenMode = zenMode,
                        isInPip = isInPip,
                        imeVisible = imeVisible,
                        anyOverlayOpen = anyOverlayOpen,
                        dockedViewportHostActive = dockedViewportHostActive,
                        hasSelectedPick = pick != null,
                        hasQuickTouchBanner = banner != null,
                        hud2dEditLayoutMode = hud2dEditLayoutMode,
                        isOneHandedActive = isOneHandedActive,
                        hudMacroStripVisible = showMacroStrip,
                        hasMacroStripClearance = hasInlineVerticalClearance,
                        hasVerticalClearance = hasInlineVerticalClearance,
                    )
                WorldInlineSubViewLayout(
                    visible = visible,
                    inlineBottomPadding = inlineBottomPadding,
                    effectiveInlineTopClearance = effectiveInlineTopClearance,
                    availableVerticalClearance = availableInlineVerticalClearance,
                    gfxStripMode = gfxStripMode,
                )
            }
            if (resolvedInlineLayout.visible) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "world_inline_subview_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) { overlayMetrics ->
                    val inlineStartPad = LocalLinkpointDensity.current.screenPadding + extraHudPadH
                    val inlineEndPad = if (
                        overlayMetrics.isConstrained &&
                        overlayMetrics.postureKind == DevicePostureKind.BOOK
                    ) {
                        inlineStartPad
                    } else {
                        maxOf(inlineStartPad, trailingDrawerClearance)
                    }
                    WorldInlineSubViewOverlayHost(
                        host = host,
                        worldSubView = worldSubView,
                        camMode = camMode,
                        onSnapFront = {
                            renderer.cameraRig.snapToPreset(
                                app.linkpoint.core.scene.CameraSnapPreset.FRONT,
                                host.session.bodyYawRadians,
                            )
                        },
                        onSelectOrbit = {
                            renderer.cameraRig.selectMode(
                                app.linkpoint.core.scene.CameraMode.ORBIT,
                                host.session.bodyYawRadians,
                            )
                        },
                        onSelectMouselook = {
                            renderer.cameraRig.selectMode(
                                app.linkpoint.core.scene.CameraMode.MOUSELOOK,
                                host.session.bodyYawRadians,
                            )
                        },
                        gfxStripMode = resolvedInlineLayout.gfxStripMode,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = inlineStartPad,
                                end = inlineEndPad,
                                bottom = resolvedInlineLayout.inlineBottomPadding,
                            )
                            .onSizeChanged { size ->
                                inlineSubViewWidthPx = size.width
                                inlineSubViewHeightPx = size.height
                            },
                    )
                }
            }

            if (!zenMode) {
                sharedMediaTarget?.let { target ->
                    SharedMediaSheet(
                        host = host,
                        hit = target.hit,
                        initialFaceIndex = target.faceIndex,
                        onFocusCamera = { pos ->
                            renderer.cameraRig.focusOn(pos)
                        },
                        onDismiss = {
                            sharedMediaTarget = null
                            host.session.clearObjectMediaFocus()
                        },
                        isHud = target.isHud,
                    )
                }
                visualLensTarget?.let { lensTarget ->
                    VisualLensHost(
                        host = host,
                        target = lensTarget,
                        surfaceViewProvider = { surfaceViewRef },
                        onDismiss = { visualLensTarget = null },
                    )
                }
                inspectAvatarAttachmentsTarget?.let { inspectTarget ->
                    val complexityReport = nearbyAvatarComplexity[inspectTarget.avatarId]
                        ?: renderer.avatarComplexityOf(inspectTarget.avatarId)
                    InspectAvatarAttachmentsSheet(
                        host = host,
                        target = inspectTarget,
                        avatarComplexity = complexityReport,
                        onDismiss = { inspectAvatarAttachmentsTarget = null },
                        modifier = Modifier.predictiveBackSheetPreview(
                            progress = worldBackPreviewState.progress,
                            reducedMotion = worldReducedMotion,
                        ),
                    )
                }
                arSpatialInspectorSubject?.let { arSubject ->
                    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
                    ArSpatialInspectorSheet(
                        subject = arSubject,
                        onDismiss = { arSpatialInspectorSubject = null },
                        deviceTier = deviceTier,
                        memoryBudgetProfile = host.memoryBudgetProfile,
                        assetCacheManager = host.caches,
                        filamentApiPreference = filamentGraphicsApi,
                        trimEventFlow = host.buildStudioTrimEvent,
                        registerAsActiveEngine = { engine -> host.registerActiveRenderEngine(engine) },
                        unregisterAsActiveEngine = { engine -> host.unregisterActiveRenderEngine(engine) },
                        hasRequestedCameraPermission = { host.hasRequestedCameraPermission() },
                        markCameraPermissionRequested = { host.markCameraPermissionRequested() },
                    )
                }
                val inspectedPin = inspectedSpatialPinId?.let { id ->
                    activeRegionSpatialPins.firstOrNull { it.id == id }
                }
                if (inspectedPin != null) {
                    val clipboard = LocalClipboard.current
                    val slurlCopiedMsg = stringResource(R.string.spatial_pin_slurl_copied)
                    val packCopiedMsg = stringResource(R.string.spatial_pin_pack_copied)
                    val sharePinTitle = stringResource(R.string.spatial_pin_share_pin)
                    val exportPackTitle = stringResource(R.string.spatial_pin_export_pack)
                    SpatialPinDetailSheet(
                        pin = inspectedPin,
                        regionPinCount = activeRegionSpatialPins.size,
                        onSetWaypoint = { pin ->
                            inspectedSpatialPinId = null
                            val _ = host.startWalkToWaypoint(pin.x, pin.y, pin.z, label = pin.title)
                            val snackbar = worldSnackbarHost
                            if (snackbar != null) {
                                val msg = ctx.getString(R.string.spatial_pin_waypoint_set, pin.title)
                                scope.launch { val _ = snackbar.showSnackbar(msg) }
                            }
                        },
                        onSharePin = { pin ->
                            val slurl = SlurlParser.buildSpatialPinSlurl(pin)
                            if (slurl.isNotBlank()) {
                                scope.launch {
                                    copySpatialPinSlurlToClipboard(clipboard, sharePinTitle, slurl)
                                    val snackbar = worldSnackbarHost
                                    if (snackbar != null) {
                                        val _ = snackbar.showSnackbar(slurlCopiedMsg)
                                    }
                                }
                                shareSpatialPinSlurl(ctx, slurl, sharePinTitle)
                            }
                        },
                        onExportRegionPack = {
                            val packSlurl = SlurlParser.buildSpatialPinPackSlurl(
                                regionName = inspectedPin.regionName,
                                pins = activeRegionSpatialPins,
                                packTitle = inspectedPin.regionName,
                            )
                            if (packSlurl != null) {
                                scope.launch {
                                    copySpatialPinSlurlToClipboard(clipboard, exportPackTitle, packSlurl)
                                    val snackbar = worldSnackbarHost
                                    if (snackbar != null) {
                                        val _ = snackbar.showSnackbar(packCopiedMsg)
                                    }
                                }
                                shareSpatialPinSlurl(ctx, packSlurl, exportPackTitle)
                            }
                        },
                        onEdit = { pin ->
                            inspectedSpatialPinId = null
                            editorSpatialPinDraft = SpatialPinEditorDraft(
                                existingPin = pin,
                                regionName = pin.regionName,
                                x = pin.x,
                                y = pin.y,
                                z = pin.z,
                                gridKey = pin.gridScope,
                            )
                        },
                        onDelete = { pin ->
                            inspectedSpatialPinId = null
                            val accountScope = host.activeSpatialPinAccountScope()
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val _ = host.spatialPinStore.deletePin(accountScope, pin.id)
                            }
                        },
                        onDismiss = { inspectedSpatialPinId = null },
                    )
                }
                editorSpatialPinDraft?.let { draft ->
                    SpatialPinEditorSheet(
                        existingPin = draft.existingPin,
                        regionName = draft.regionName,
                        x = draft.x,
                        y = draft.y,
                        z = draft.z,
                        gridKey = draft.gridKey,
                        onSave = { saved ->
                            editorSpatialPinDraft = null
                            val accountScope = host.activeSpatialPinAccountScope()
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val _ = host.spatialPinStore.upsertPin(accountScope, saved)
                            }
                        },
                        onDismiss = { editorSpatialPinDraft = null },
                    )
                }
                quickBuyTarget?.let { rawBuyHit ->
                    val objectProperties by host.session.objectProperties.collectAsStateWithLifecycle()
                    val rawBuyTargetId = rawBuyHit.fullId ?: rawBuyHit.obj.fullId
                    val liveBuyObj = if (!rawBuyHit.isAvatar && rawBuyTargetId != null) {
                        host.session.scene.findByFullId(rawBuyTargetId) ?: rawBuyHit.obj
                    } else {
                        rawBuyHit.obj
                    }
                    val buyHit = resolveLinksetRootHit(host.session.scene, rawBuyHit, liveBuyObj)
                    val buyTargetId = buyHit.fullId ?: buyHit.obj.fullId
                    val buyProps = buyTargetId?.let { objectProperties[it] }
                        ?: host.session.objectPropertiesFor(buyHit.obj.localId, buyTargetId)
                    val buyDisplayName = buyProps?.name?.takeIf { it.isNotBlank() }
                        ?: buyTargetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.world_unnamed_object)
                    val saleDetailsFailedBanner = stringResource(
                        R.string.world_quick_buy_sale_details_failed,
                        buyDisplayName,
                    )
                    val notForSaleBanner = stringResource(
                        R.string.world_quick_buy_not_for_sale,
                        buyDisplayName,
                    )
                    LaunchedEffect(buyHit, buyProps) {
                        if (buyProps == null) {
                            delay(5_000L)
                            quickBuyTarget = null
                            quickTouchBanner = buyHit to saleDetailsFailedBanner
                        } else if (!buyProps.isForSale) {
                            quickBuyTarget = null
                            quickTouchBanner = buyHit to notForSaleBanner
                        }
                    }
                    if (buyProps != null && buyProps.isForSale) {
                        ObjectBuySheet(
                            host = host,
                            hit = buyHit,
                            props = buyProps,
                            displayName = buyDisplayName,
                            onDismiss = { quickBuyTarget = null },
                            onPurchased = { msg ->
                                quickBuyTarget = null
                                quickTouchBanner = buyHit to msg
                            },
                        )
                    }
                }
            }

            // Persistent 3D local chat bar anchored at the bottom (lifts flush above soft keyboard via shell IME insets).
            // Voice live captions are hosted in their own unified VOICE_CAPTIONS 2D HUD cluster slot.
            val liveCaptionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
            val liveVoiceState by host.session.voice.state.collectAsStateWithLifecycle()
            val showLiveCaptionsOverlay = shouldShowLiveCaptionsOverlay(
                supported = liveCaptionState.supported,
                enabled = liveCaptionState.enabled,
                voiceConnected = liveVoiceState == app.linkpoint.core.voice.VoiceSessionState.CONNECTED,
                hasTranscript = liveCaptionState.hasTranscript,
                zenMode = zenMode,
                camControlsExpanded = camControlsExpanded,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
            )
            val showLiveCaptionsPlaceholder = !showLiveCaptionsOverlay && shouldShowLiveCaptionsPlaceholder(
                supported = liveCaptionState.supported,
                zenMode = zenMode,
                camControlsExpanded = camControlsExpanded,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
                isOneHandedActive = isOneHandedActive,
            )
            val showChatBarContent = chatBarVisible &&
                activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT &&
                !camControlsExpanded
            if (showLiveCaptionsOverlay || showLiveCaptionsPlaceholder) {
                WorldHud2dClusterSlot(
                    boxScope = boxScope,
                    metrics = metrics,
                    clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                    defaultAlignment = Alignment.BottomCenter,
                    defaultModeModifier = Modifier.padding(
                        start = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH,
                        end = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH,
                        bottom = chatBarMinHeight + 12.dp + extraHudPadBottom,
                    ),
                ) {
                    if (showLiveCaptionsOverlay) {
                        DisposableEffect(Unit) {
                            onDispose {
                                liveCaptionHeightPxState.intValue = 0
                                liveCaptionOffsetPxState.intValue = 0
                            }
                        }
                        val projectedLabelsForCaptions by renderer.projectedWorldLabels.collectAsStateWithLifecycle()
                        val radarBlipsForCaptions by host.soundController.radarBlips.collectAsStateWithLifecycle()
                        val positionedSpeakerIds = remember(
                            projectedLabelsForCaptions,
                            radarBlipsForCaptions,
                            effectiveShowVoiceCaptionBubbles,
                            effectiveShowEdgeVoiceCaptionPills,
                        ) {
                            if (!effectiveShowVoiceCaptionBubbles && !effectiveShowEdgeVoiceCaptionPills) {
                                emptySet()
                            } else {
                                val ids = LinkedHashSet<UUID>()
                                if (effectiveShowVoiceCaptionBubbles) {
                                    for (label in projectedLabelsForCaptions) {
                                        if (label.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE) {
                                            val id = label.avatarFullId ?: continue
                                            val _ = ids.add(id)
                                        }
                                    }
                                }
                                if (effectiveShowEdgeVoiceCaptionPills) {
                                    for (blip in radarBlipsForCaptions) {
                                        if (blip.kind == SoundRadarBlipKind.VOICE && !blip.captionText.isNullOrBlank()) {
                                            val id = blip.sourceId ?: continue
                                            val _ = ids.add(id)
                                        }
                                    }
                                }
                                ids
                            }
                        }
                        VoiceLiveCaptionOverlay(
                            host = host,
                            scale = hudOverlayLayout.voiceCaptionsScale,
                            positionedSpeakerIds = positionedSpeakerIds,
                            onOffsetYPxChanged = { liveCaptionOffsetPxState.intValue = it },
                            recessed = hudEditLayoutMode,
                            modifier = Modifier
                                .onSizeChanged { liveCaptionHeightPxState.intValue = it.height },
                        )
                    } else {
                        Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.VOICE_CAPTIONS)
                    }
                }
            }
            if (showChatBarContent || (!zenMode && hud2dEditLayoutMode)) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "world_chat_bar_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) { overlayMetrics ->
                    val effectiveChatBarMaxWidth = if (
                        overlayMetrics.isConstrained &&
                        overlayMetrics.postureKind == DevicePostureKind.BOOK
                    ) {
                        minOf(
                            chatBarMaxWidth,
                            (overlayMetrics.paneWidthDp - (8.dp + extraHudPadH) * 2).coerceAtLeast(0.dp),
                        )
                    } else {
                        chatBarMaxWidth
                    }
                    val effectiveChatViewportWidthDp = if (overlayMetrics.isConstrained) {
                        overlayMetrics.paneWidthDp
                    } else {
                        maxWidth
                    }
                    val effectiveChatViewportHeightDp = if (overlayMetrics.isConstrained) {
                        overlayMetrics.paneHeightDp
                    } else {
                        maxHeight
                    }
                    val effectiveChatTrailingClearance = if (
                        overlayMetrics.isConstrained &&
                        overlayMetrics.postureKind == DevicePostureKind.BOOK
                    ) {
                        0.dp
                    } else {
                        trailingDrawerClearance
                    }
                    val chatBarLayoutOrientation = Hud2dLayoutOrientation.fromViewport(
                        viewportWidthDp = maxWidth.value,
                        viewportHeightDp = maxHeight.value,
                    )
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = hud2dEditLayoutMode && !overlayMetrics.isConstrained,
                        viewportWidthDp = effectiveChatViewportWidthDp,
                        viewportHeightDp = effectiveChatViewportHeightDp,
                        layoutSettings = hudOverlayLayout,
                        thumbstickPlacement = thumbstickPlacement,
                        protectedTopEndBounds = protectedTopEndBounds,
                        defaultAlignment = Alignment.BottomCenter,
                        modifier = Modifier.widthIn(max = effectiveChatBarMaxWidth),
                        defaultModeModifier = Modifier.padding(
                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH,
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH,
                            top = 6.dp,
                            bottom = 6.dp + extraHudPadBottom,
                        ),
                        trailingDrawerClearanceDp = effectiveChatTrailingClearance,
                        imeBottomInsetDp = metrics.imeBottomInsetDp,
                        resolvedBoundsOverride = if (overlayMetrics.isConstrained) {
                            null
                        } else {
                            resolved2dClusterPlacements[Hud2dClusterId.CHAT_BAR]?.bounds
                        },
                        resolvedSnappedPositionOverride = if (overlayMetrics.isConstrained) {
                            null
                        } else {
                            resolved2dClusterPlacements[Hud2dClusterId.CHAT_BAR]?.snappedPosition
                        },
                        dragPreviewContext = if (overlayMetrics.isConstrained) {
                            null
                        } else {
                            metrics.hud2dDragPreviewContext
                        },
                        suspendCustomPositions = isOneHandedActive || overlayMetrics.isConstrained,
                        layoutOrientation = chatBarLayoutOrientation,
                        onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(Hud2dClusterId.CHAT_BAR, wDp, hDp) },
                        onCommitPosition = { id, pos ->
                            host.setHud2dClusterPosition(
                                clusterId = id,
                                position = pos,
                                orientation = chatBarLayoutOrientation,
                            )
                        },
                        onResetClusterPosition = { id ->
                            host.clearHud2dClusterPosition(
                                clusterId = id,
                                orientation = chatBarLayoutOrientation,
                            )
                        },
                        onDragGuideChange = { active2dDragGuide = it },
                    ) {
                        if (showChatBarContent) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.widthIn(max = effectiveChatBarMaxWidth),
                            ) {
                                DisposableEffect(Unit) {
                                    onDispose { chatInputBarHeightPxState.intValue = 0 }
                                }
                                WorldChatBar(
                                    host = host,
                                    focusRequester = worldChatFocusRequester,
                                    onOpenFullChat = onFocusChat,
                                    onMessageSent = { requestViewportFocus(clearComposeFocus = false) },
                                    onDismissed = {
                                        if (shouldRestoreViewportFocusAfterChatDismissal(
                                                isActive = isActive,
                                                anyOverlayOpen = anyOverlayOpen,
                                                textInputFocused = host.worldInput.textInputFocused,
                                                isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                                                composeHudFocused = composeHudFocused,
                                            )
                                        ) {
                                            requestViewportFocus(clearComposeFocus = true)
                                        }
                                    },
                                    compactLayout = isCompactChatBar,
                                    barMinHeight = chatBarMinHeight,
                                    feedExpanded = chatMiniFeedExpanded,
                                    onFeedExpandedChange = { expanded ->
                                        applyOverlayState(currentOverlayState().setChatMiniFeedExpanded(expanded))
                                    },
                                    onInputBarHeightChanged = { chatInputBarHeightPxState.intValue = it },
                                    onOpenCommandPaletteVoice = {
                                        selectedPick = null
                                        camControlsExpanded = false
                                        commandPaletteStartVoice = true
                                        activeTool = ActiveWorldTool.COMMAND_PALETTE
                                    },
                                    recessed = hudEditLayoutMode,
                                    modifier = Modifier
                                        .then(
                                            if (chatMiniFeedExpanded) {
                                                Modifier.predictiveBackSheetPreview(
                                                    progress = worldBackPreviewState.progress,
                                                    reducedMotion = worldReducedMotion,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        ),
                                )
                            }
                        } else {
                            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.CHAT_BAR)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldScreenState.WorldHudActionClusterContent(
    metrics: WorldHudLayoutMetrics,
) {
    with(metrics) {
        DisposableEffect(Unit) {
            onDispose {
                actionClusterWidthPx = 0
                actionClusterHeightPx = 0
            }
        }
        Box {
            WorldCamFlyActionCluster(
                host = host,
                renderer = renderer,
                bottomSlots = bottomSlots,
                extraHudPadH = extraHudPadH,
                trailingDrawerClearance = trailingDrawerClearance,
                hudBottomClearance = hudBottomClearance,
                useExternalPlacement = true,
                inputEnabled = !anyOverlayOpen,
                chatMiniFeedExpanded = chatMiniFeedExpanded,
                displayedHud = displayedHud,
                rlvaCanShowHud = rlvaCanShowHud,
                hudPanExpanded = hudPanExpanded,
                onHudPanExpandedChange = { hudPanExpanded = it },
                hudEditLayoutMode = hudEditLayoutMode,
                onHudEditLayoutModeChange = { next ->
                    if (next) exitHud2dEditLayoutMode()
                    hudEditLayoutMode = next
                },
                onHudScalePercentChange = { hudScalePercent = it },
                isNarrowActionStack = isNarrowActionStack,
                maxClusterWidthDp = oneHandedLayout?.outerStackWidthDp?.dp ?: Dp.Unspecified,
                actionChipMinHeight = actionChipMinHeight,
                actionSpacing = actionSpacing,
                isSeated = isSeated,
                isFlying = isFlying,
                isConnected = isConnected,
                isGroundSitting = isGroundSitting,
                parcelAllowsFly = parcelAllowsFly,
                rlvaCanFly = rlvaCanFly,
                rlvaCanSitGround = rlvaCanSitGround,
                rlvaCanUnsit = rlvaCanUnsit,
                hapticsEnabled = hapticsEnabled,
                scriptControls = scriptControls,
                upInteraction = upInteraction,
                downInteraction = downInteraction,
                onPulseVerticalStep = ::pulseVerticalStep,
                onCancelVerticalStep = {
                    upStepJob?.cancel()
                    stepUp = 0
                },
                camMode = camMode,
                touchFirePressed = touchFirePressed,
                onTouchFirePressedChange = { touchFirePressed = it },
                camControlsExpanded = camControlsExpanded,
                onToggleCameraControls = { setCameraControlsExpanded(!camControlsExpanded) },
                isCameraDecoupled = isCameraDecoupled,
                localHoverHeight = localHoverHeight,
                visibleHudIds = visibleHudIds,
                wornHuds = wornHuds,
                detachedSessionHuds = detachedSessionHuds,
                onOpenHudMenu = { hudMenuOpen = true },
                onSizeChanged = { w, h ->
                    val maxOuterWidthPx = oneHandedLayout?.outerStackWidthDp?.let {
                        with(density) { it.dp.roundToPx() }
                    }
                    val maxActionHeightPx = oneHandedLayout?.actionClusterBounds?.height?.let {
                        with(density) { it.dp.roundToPx() }
                    }
                    actionClusterWidthPx = if (maxOuterWidthPx != null) w.coerceAtMost(maxOuterWidthPx) else w
                    actionClusterHeightPx = if (maxActionHeightPx != null) h.coerceAtMost(maxActionHeightPx) else h
                },
                hudLowerOffsetActive = hudLowerOffsetActive,
                onToggleHudLowerOffset = { hudLowerOffsetActive = !hudLowerOffsetActive },
                inlineCamGfxOverlayVisible = hudVisibility.showInlineCamGfxOverlay,
                onToggleInlineCamGfxOverlay = host::toggleHudInlineCamGfxOverlayVisible,
            )
        }
    }
}

@Composable
private fun WorldScreenState.WorldHudMovementPadContent(
    metrics: WorldHudLayoutMetrics,
) {
    with(metrics) {
        DisposableEffect(Unit) {
            onDispose {
                movementPadWidthPx = 0
                movementPadHeightPx = 0
            }
        }
        Box {
            WorldMovementPadOverlay(
                host = host,
                isConnected = isConnected,
                bottomSlots = bottomSlots,
                extraHudPadH = extraHudPadH,
                trailingDrawerClearance = trailingDrawerClearance,
                hudBottomClearance = hudBottomClearance,
                hudEditLayoutMode = hudEditLayoutMode,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                useExternalPlacement = true,
                inputEnabled = !anyOverlayOpen,
                hardwareInputEnabled = inputConfig.keyboardEnabled || inputConfig.gamepadEnabled,
                chatMiniFeedExpanded = chatMiniFeedExpanded,
                movementPadRevealed = movementPadRevealed,
                onMovementPadRevealedChange = { movementPadRevealed = it },
                movementControlStyle = movementControlStyle,
                camMode = camMode,
                alwaysRun = alwaysRun,
                rlvaCanAlwaysRun = rlvaCanAlwaysRun,
                hapticsEnabled = hapticsEnabled,
                joystickHorizontalMode = joystickHorizontalMode,
                isNarrowActionStack = isNarrowActionStack,
                isTabletViewport = isTabletViewport,
                compactDpadToolbar = maxHeight > 0.dp && maxHeight < 400.dp,
                joystickDiameter = joystickDiameter,
                dpadButtonSize = dpadButtonSize,
                movementButtonSize = movementButtonSize,
                movementSpacing = movementSpacing,
                onTouchJoystickStateChange = { touchJoystickState = it },
                onPulseForwardStep = ::pulseForwardStep,
                onPulseTurnStep = ::pulseTurnStep,
                onPulseStrafeStep = ::pulseStrafeStep,
                fwdInteraction = fwdInteraction,
                leftInteraction = leftInteraction,
                rightInteraction = rightInteraction,
                backInteraction = backInteraction,
                onSizeChanged = { w, h ->
                    movementPadWidthPx = w
                    movementPadHeightPx = h
                },
            )
        }
    }
}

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
            val liveHeightDp = (targetDetentHeight - with(density) { dockedDragDeltaPx.toDp() })
                .coerceIn(peekHeightDp, expandedHeightDp)
            val animatedDockMaxHeight by animateDpAsState(
                targetValue = targetDetentHeight,
                label = "world_docked_host_height",
            )
            val effectiveDockMaxHeight = when {
                dockedTrailingDrawerActive -> dockedHostLayout.maxHeightDp
                activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded -> dockedHostLayout.maxHeightDp
                isDockedDragging -> liveHeightDp
                else -> animatedDockMaxHeight
            }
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

            fun dismissDockedTool() {
                performHaptic(HapticEffect.SLIDER_STEP)
                if (camControlsExpanded) {
                    camControlsExpanded = false
                } else if (activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT) {
                    activeTool = ActiveWorldTool.NONE
                }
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
                onDismissDockedTool = ::dismissDockedTool,
                backPreviewProgress = worldBackPreviewState.progress,
                reducedMotion = worldReducedMotion,
                scrollableBody = !camControlsExpanded && activeTool == ActiveWorldTool.TERRAIN_SCULPT,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_active_tool_sheet"),
                ) {
                    CompositionLocalProvider(LocalPanelHeaderFocusRequester provides activeDrawerFocusRequester) {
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
                                                imageVector = Icons.Filled.RestartAlt,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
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
                                    surfaceViewRef?.let { SnapshotCapture.captureSurfaceBitmap(it) }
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
                                    onClose = {
                                        activeTool = ActiveWorldTool.NONE
                                        buildStudioTarget = null
                                        buildMultiSelectMode = false
                                        buildMultiSelectedIds = emptyList()
                                        buildEditLinkedMode = false
                                        buildFaceDropperActive = false
                                        buildFaceDropperPreviousDetent = null
                                    },
                                    externalBatchPositionHistory = buildBatchPositionHistory,
                                    externalTransformSyncRevision = buildExternalTransformSyncRevision,
                                    embeddedInSheet = true,
                                    collapsedOverride = dockedPeekCollapsed,
                                    onToggleCollapsedOverride = ::toggleDockedPeek,
                                    onCaptureViewportBitmap = {
                                        surfaceViewRef?.let { SnapshotCapture.captureSurfaceBitmap(it) }
                                    },
                                    onStartFaceDropper = {
                                        if (!buildFaceDropperActive) {
                                            buildFaceDropperPreviousDetent = dockedDetent
                                            buildFaceDropperActive = true
                                            applyDockedDetent(DockedViewportDetent.PEEK)
                                        }
                                    },
                                    externalStatusBanner = buildFaceDropperStatus,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            activeTool == ActiveWorldTool.TERRAIN_SCULPT -> {
                                val terrainParcel = host.session.parcel.collectAsStateWithLifecycle().value
                                val terrainRegion = host.session.region.collectAsStateWithLifecycle().value
                                val terrainCanTerraform = host.session.canTerraformCurrentParcel(
                                    parcel = terrainParcel,
                                    region = terrainRegion,
                                )
                                TerrainSculptDockedPanel(
                                    action = terrainSculptAction,
                                    brushSize = terrainSculptBrushSize,
                                    radiusMeters = terrainSculptRadiusMeters,
                                    strengthFraction = terrainSculptStrength,
                                    cameraMode = terrainSculptCameraMode,
                                    sampleMode = terrainSculptSampleMode,
                                    lockedHeightMeters = terrainSculptLockedHeight,
                                    canTerraform = terrainCanTerraform,
                                    regionBlocksTerraform = terrainRegion?.blockTerraform == true,
                                    onSelectAction = { nextAction ->
                                        terrainSculptAction = nextAction
                                        if (nextAction != app.linkpoint.core.model.TerraformAction.FLATTEN) {
                                            terrainSculptSampleMode = false
                                        }
                                    },
                                    onSelectBrushSize = { nextSize ->
                                        terrainSculptBrushSize = nextSize.coerceIn(0, 2)
                                        terrainSculptRadiusMeters = terrainBrushSizeDefaultRadius(nextSize)
                                    },
                                    onRadiusChange = { terrainSculptRadiusMeters = it.coerceIn(2f, 12f) },
                                    onStrengthChange = { terrainSculptStrength = it.coerceIn(0.05f, 1.0f) },
                                    onCameraModeChange = { terrainSculptCameraMode = it },
                                    onToggleSampleMode = {
                                        terrainSculptSampleMode = !terrainSculptSampleMode
                                        if (terrainSculptSampleMode) {
                                            terrainSculptCameraMode = false
                                        }
                                    },
                                    onClearLockedHeight = { terrainSculptLockedHeight = null },
                                    onHaptic = performHaptic,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            activeTool == ActiveWorldTool.SCRIPT_DEBUG -> {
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
                                    onClose = {
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    collapsedOverride = dockedPeekCollapsed,
                                    onToggleCollapsedOverride = ::toggleDockedPeek,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            else -> Unit
                        }
                    }
                }
            }
        }
    }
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
    val selectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
    val closeSoftKeyLabel = stringResource(R.string.shell_soft_key_close)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = closeSoftKeyLabel,
            onInvoke = { currentOnDismissDockedTool() },
        ),
    )

    val clampedDockMaxHeight = if (viewportMaxHeight > 0.dp) {
        effectiveDockMaxHeight.coerceAtMost(viewportMaxHeight)
    } else {
        effectiveDockMaxHeight
    }

    ThemedDockedSheetSurface(
        accentColor = cs.primary,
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
                        .audioClickable(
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
                                    DockedViewportDragOutcome.Dismiss -> currentOnDismissDockedTool()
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
                                                cs.outline.copy(alpha = 0.4f)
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

@Composable
internal fun WorldScreenState.WorldPhototoolsDrawer(
    onOpenVisualLens: () -> Unit,
    onHideHud: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    PhototoolsDrawer(
        host = host,
        cameraRig = renderer.cameraRig,
        capturing = capturingPhoto,
        captureStatus = captureStatus,
        selectedFormat = selectedSnapshotFormat,
        selectedResolution = selectedSnapshotResolution,
        onSelectFormat = { selectedSnapshotFormat = it },
        onSelectResolution = { selectedSnapshotResolution = it },
        compositionGuideMode = compositionGuideMode,
        onSelectCompositionGuideMode = { compositionGuideMode = it },
        showAspectFrameMask = showAspectFrameMask,
        onToggleAspectFrameMask = { showAspectFrameMask = it },
        customSnapshotSize = customSnapshotSize,
        onCustomSnapshotSizeChange = { customSnapshotSize = it },
        onCapture2d = { trigger2dSnapshot() },
        onUploadSnapshotToSl = { triggerUploadSnapshotToSl() },
        onCapture360 = { trigger360Panorama() },
        onOpenEepEditor = {
            if (canOpenEepEditor(rlvaEnabled, host.session.rlva.canSetEnvironment())) {
                activeTool = ActiveWorldTool.EEP_EDITOR
            }
        },
        onOpenVisualLens = onOpenVisualLens,
        onHideHud = onHideHud,
        onCameraChanged = {},
        onClose = onClose,
        embeddedInSheet = true,
        collapsedOverride = collapsedOverride,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        gyroViewfinderState = gyroViewfinderState,
        onToggleGyroViewfinder = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.setEnabled(enabled)
            if (enabled) {
                renderer.cameraRig.beginGyroViewfinder()
            } else {
                renderer.cameraRig.endGyroViewfinder()
            }
        },
        onRecenterGyroViewfinder = {
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.recenter()
        },
        onToggleGyroLock = {
            performHaptic(HapticEffect.CHIP_TAP)
            val nextLocked = !gyroViewfinderState.locked
            if (!nextLocked) {
                renderer.cameraRig.beginGyroViewfinder()
            }
            gyroViewfinder.setLocked(nextLocked)
        },
        onGyroSensitivityChange = { gyroViewfinder.setSensitivity(it) },
        onGyroDutchRollChange = { gyroViewfinder.setDutchRollEnabled(it) },
        captureMode = phototoolsCaptureMode,
        onSelectCaptureMode = { phototoolsCaptureMode = it },
        videoRecordingSupported = renderer.supportsViewportVideoRecording,
        videoRecordingStateFlow = renderer.videoRecordingState,
        studioLightThermalCapActive = studioLightThermalCapActive,
        liveDofFocusDistanceMetersFlow = renderer.liveDofFocusDistanceMeters,
        freezeFrameEnabled = freezeFrameEnabled,
        onToggleFreezeFrame = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            setFreezeFrameEnabled(enabled)
        },
        cameraPassthroughState = cameraPassthroughState,
        cameraPassthroughNotice = cameraPassthroughNotice,
        onSelectStudioBackdrop = ::selectStudioBackdrop,
        onToggleCameraPassthroughLens = ::toggleCameraPassthroughLens,
        onRecenterCameraPassthrough = ::recenterCameraPassthrough,
        onToggleLiveLightMatch = ::toggleLiveLightMatch,
        onResetArCoreAnchor = ::resetArCoreAnchor,
        selectedVideoResolution = selectedVideoResolution,
        onSelectVideoResolution = { selectedVideoResolution = it },
        selectedVideoAudioMode = selectedVideoAudioMode,
        onSelectVideoAudioMode = { selectedVideoAudioMode = it },
        onStartVideoRecording = {
            performHaptic(HapticEffect.CHIP_TAP)
            val started = renderer.startVideoRecording(
                resolution = selectedVideoResolution,
                metadata = currentSnapshotMetadata(),
                audioMode = selectedVideoAudioMode,
            )
            if (started) {
                setFreezeFrameEnabled(false)
            } else {
                performHaptic(HapticEffect.REJECT)
            }
        },
        onStopVideoRecording = {
            performHaptic(HapticEffect.CHIP_TAP)
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        },
        onShareVideoClip = { clip ->
            performHaptic(HapticEffect.CHIP_TAP)
            val launched = ViewportVideoMediaStore.launchVideoShareIntent(
                context = ctx,
                clip = clip,
                chooserTitle = ctx.getString(R.string.phototools_video_share_chooser),
            )
            if (!launched) {
                performHaptic(HapticEffect.REJECT)
                captureStatus = ctx.getString(R.string.phototools_video_share_failed)
            }
        },
        selectedReplayWindowSeconds = selectedReplayWindowSeconds,
        onSelectReplayWindowSeconds = { selectedReplayWindowSeconds = it },
        onArmReplayBuffer = armReplayBufferAction,
        onDisarmReplayBuffer = disarmReplayBufferAction,
        onSaveReplayClip = saveReplayClipAction,
        onPreviewCameraRail = previewCameraRailAction,
        onRecordCameraRail = recordCameraRailAction,
        onStopCameraRail = stopCameraRailAction,
        onOpenPoser = { activeTool = ActiveWorldTool.POSER },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorldScreenState.WorldModalToolSheetHost(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pictureInPictureEnabled by host.pictureInPictureEnabled.collectAsStateWithLifecycle()
    with(boxScope) {
        with(metrics) {
            // Bottom Sheet: Camera Modes & Categorized World Tools Modal Sheets (never top-anchored)
            if (!zenMode && pick == null) {
                if (!showSnapshotPreview && activeTool == ActiveWorldTool.COMMAND_PALETTE) {
                    WorldCommandPaletteSheet(
                        host = host,
                        startVoiceOnOpen = commandPaletteStartVoice,
                        playTransitionSound = false,
                        onDismiss = {
                            commandPaletteStartVoice = false
                            activeTool = ActiveWorldTool.NONE
                        },
                        onDispatchShortcutAction = { actionId ->
                            dispatchCommandPaletteShortcut(
                                actionId = actionId,
                                host = host,
                                onOpenMoreDestination = onOpenMoreDestination,
                                onOpenWorldMap = onOpenWorldMap,
                                onOpenWorldTool = { tool -> openTool(tool) },
                            )
                        },
                        modifier = Modifier.predictiveBackSheetPreview(
                            progress = worldBackPreviewState.progress,
                            reducedMotion = worldReducedMotion,
                        ),
                    )
                } else if (!showSnapshotPreview && activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET) {
                    val toolSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    val isToolsMenu = activeTool == ActiveWorldTool.TOOLS_MENU
                    val modalToolPaneTitle = when (activeTool) {
                        ActiveWorldTool.TOOLS_MENU -> stringResource(R.string.world_tools_sheet_title)
                        ActiveWorldTool.VOICE_MIXER -> stringResource(R.string.social_voice_title)
                        ActiveWorldTool.RLVA_AUDIT -> "RLVa Status & Audit"
                        ActiveWorldTool.LOVENSE_CONTROL -> stringResource(R.string.settings_lovense_sheet_title)
                        ActiveWorldTool.LSL_BRIDGE -> stringResource(R.string.lsl_bridge_sheet_title)
                        ActiveWorldTool.AVATAR_HEALTH -> stringResource(R.string.world_avatar_health_title)
                        ActiveWorldTool.PARCEL_BUDGET -> stringResource(R.string.world_parcel_budget_title)
                        ActiveWorldTool.GRIEF_GUARD_TRAY -> stringResource(R.string.world_grief_guard_tray_title)
                        ActiveWorldTool.GESTURES -> stringResource(R.string.world_gestures_title)
                        ActiveWorldTool.TARGET_PICKER -> stringResource(R.string.world_target_picker_title)
                        else -> stringResource(R.string.world_tools_sheet_title)
                    }
                    WorldModalToolSheet(
                        onDismissRequest = { activeTool = ActiveWorldTool.NONE },
                        isToolsMenu = isToolsMenu,
                        paneTitleText = modalToolPaneTitle,
                        sheetState = toolSheetState,
                        accentColor = cs.primary,
                        closeTestTag = "world_tools_close_button",
                        playTransitionSound = false,
                        headerFocusRequester = activeDrawerFocusRequester,
                        modifier = Modifier
                            .testTag(if (isToolsMenu) "world_tools_drawer" else "world_active_tool_sheet")
                            .predictiveBackSheetPreview(
                                progress = worldBackPreviewState.progress,
                                reducedMotion = worldReducedMotion,
                            ),
                    ) {
                        when (activeTool) {
                            ActiveWorldTool.TOOLS_MENU -> {
                                WorldToolsMenuSheetContent(
                                    avatarPoseEnabled = avatarPoseState.enabled,
                                    liveFaceStreaming = liveFaceState.isStreaming || liveFaceState.userRequested,
                                    onToggleLiveFace = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        onToggleLiveFace()
                                    },
                                    aoEnabled = aoRuntime.enabled,
                                    aoSlotShortLabel = stringResource(aoRuntime.detectedSlot.shortLabelRes()),
                                    activeTool = activeTool,
                                    miniMapVisible = miniMapState.visible,
                                    quickTouch = quickTouch,
                                    statsVisible = showRenderStats || perfMonitorEnabled,
                                    lagMeterVisible = showLagMeter,
                                    pictureInPictureEnabled = pictureInPictureEnabled,
                                    developerMode = developerMode,
                                    diagnosticPickMode = diagnosticPickMode,
                                    rlvaEnabled = rlvaEnabled,
                                    rlvaRestrictionsCount = rlvaRestrictions.size,
                                    lovenseEnabled = lovenseConfig.enabled,
                                    lovensePanicStopped = lovenseStatus.panicStopped,
                                    lslBridgeActive = host.lslBridgeStatus.collectAsStateWithLifecycle().value.let {
                                        it.flightAssistBoostActive || it.moveLockActive
                                    },
                                    complexityXRayEnabled = complexityXRayEnabled,
                                    onToggleComplexityXRay = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        host.setComplexityXRayEnabled(!complexityXRayEnabled)
                                    },
                                    objectBudgetXRayEnabled = objectBudgetXRayEnabled,
                                    onToggleObjectBudgetXRay = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        host.setObjectBudgetXRayEnabled(!objectBudgetXRayEnabled)
                                    },
                                    mcpActiveOrKilled = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged,
                                    griefPanicShieldActive = griefPanicShield.active,
                                    griefGuardIncidentCount = griefGuardState.activeIncidentCount,
                                    recentTeleports = recentTeleports,
                                    canTeleportNow = PlacesUiLogic.canExecuteLocationTeleport(
                                        connectionState = connectionState,
                                        rlvaEnabled = rlvaEnabled,
                                        canTeleportLocation = host.session.rlva.canTeleportLocation(),
                                    ),
                                    rlvaTeleportBlocked = rlvaEnabled && !host.session.rlva.canTeleportLocation(),
                                    isOffline = connectionState != ConnectionState.CONNECTED,
                                    onSelectTool = { tool ->
                                        selectedPick = null
                                        if (tool == ActiveWorldTool.COMMAND_PALETTE) {
                                            commandPaletteStartVoice = false
                                        }
                                        activeTool = tool
                                    },
                                    onCaptureSnapshot = {
                                        activeTool = ActiveWorldTool.NONE
                                        trigger2dSnapshot()
                                    },
                                    onOpenCameraPresets = {
                                        setCameraControlsExpanded(true)
                                    },
                                    onOpenWorldMap = {
                                        activeTool = ActiveWorldTool.NONE
                                        onOpenWorldMap()
                                    },
                                    onDropSpatialPin = {
                                        val pos = host.session.agentPosition.value
                                        openDropSpatialPinAt(pos?.x ?: 128f, pos?.y ?: 128f, pos?.z ?: 25f)
                                    },
                                    onToggleMiniMap = {
                                        val enable = !miniMapState.visible
                                        host.setMiniMapVisible(enable)
                                        if (enable) {
                                            selectedPick = null
                                            activeTool = ActiveWorldTool.NONE
                                        }
                                    },
                                    onToggleQuickTouch = { host.setQuickTouchEnabled(!quickTouch) },
                                    onTogglePictureInPicture = { host.setPictureInPictureEnabled(!pictureInPictureEnabled) },
                                    onToggleStats = {
                                        val statsVisible = showRenderStats || perfMonitorEnabled
                                        if (statsVisible) {
                                            host.setShowRenderStats(false)
                                            if (perfMonitorEnabled) host.setPerformanceMonitorEnabled(false)
                                        } else {
                                            host.setShowRenderStats(true)
                                        }
                                    },
                                    onToggleLagMeter = {
                                        host.setShowLagMeter(!showLagMeter)
                                    },
                                    onToggleDiagnosticPick = {
                                        diagnosticPickMode = !diagnosticPickMode
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    onPanicStopLovense = { host.panicStopLovense() },
                                    onTriggerMcpKillSwitch = {
                                        host.triggerMcpKillSwitch("World Tools")
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    onToggleGriefPanicShield = {
                                        val _ = host.toggleGriefPanicShield()
                                    },
                                    onOpenMoreDestination = { dest ->
                                        activeTool = ActiveWorldTool.NONE
                                        onOpenMoreDestination(dest)
                                    },
                                    onOpenAreaSearch = {
                                        activeTool = ActiveWorldTool.NONE
                                        val onOpenDockedPane = this@WorldModalToolSheetHost.onOpenDockedPane
                                        if (isSplitCockpitDocked && onOpenDockedPane != null) {
                                            onOpenDockedPane(SplitCockpitPane.OBJECTS)
                                        } else {
                                            onOpenMoreDestination("AREA_SEARCH")
                                        }
                                    },
                                    onOpenDiagnosticsMore = {
                                        activeTool = ActiveWorldTool.NONE
                                        scope.launch {
                                            surfaceViewRef?.let {
                                                SnapshotCapture.captureBugReportSnapshot(it)
                                                    ?.let(host::updateCachedViewportSnapshot)
                                            }
                                        }
                                        onOpenMoreDestination("DIAGNOSTICS")
                                    },
                                    onTeleportHistoryEntry = { entry ->
                                        performHaptic(HapticEffect.CONFIRM)
                                        activeTool = ActiveWorldTool.NONE
                                        host.teleportToHistoryLocation(entry)
                                    },
                                    onOpenFullTeleportHistory = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        host.openPlacesDrawer(PlacesTab.HISTORY)
                                        openTool(ActiveWorldTool.PLACES)
                                    },
                                    onClose = { activeTool = ActiveWorldTool.NONE },
                                    onHapticChipTap = { performHaptic(HapticEffect.CHIP_TAP) },
                                )
                            }

                            else -> Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = 4.dp),
                            ) {
                                when (activeTool) {
                                    ActiveWorldTool.VOICE_MIXER -> if (!isSplitCockpitDocked) {
                                        VoiceControlsSheet(
                                            host = host,
                                            onClose = { activeTool = ActiveWorldTool.NONE },
                                            embeddedInSheet = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    ActiveWorldTool.RLVA_AUDIT -> RlvaAuditSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.LOVENSE_CONTROL -> LovenseControlSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.LSL_BRIDGE -> LslBridgeControlSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.AVATAR_HEALTH -> AvatarHealthSheet(
                                        host = host,
                                        onResetSkeleton = {
                                            host.resetAvatarPose()
                                            renderer.resetAvatarSkeleton(host.session.selfId)
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        onOpenAnimationExplorer = { activeTool = ActiveWorldTool.ANIMATION_EXPLORER },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.PARCEL_BUDGET -> ParcelBudgetInspectorSheet(
                                        host = host,
                                        onFocusObject = { row ->
                                            row.worldPos?.let { pos ->
                                                renderer.cameraRig.focusOn(pos)
                                            }
                                        },
                                        onInspectObject = { row ->
                                            val sceneObj = host.session.scene.get(row.localId)
                                                ?: row.fullId?.let { host.session.scene.findByFullId(it) }
                                            if (sceneObj != null) {
                                                val pos = host.session.scene.worldTransform(sceneObj)?.first ?: sceneObj.position
                                                openPick(
                                                    app.linkpoint.core.scene.PickHit(
                                                        obj = sceneObj,
                                                        distance = 0f,
                                                        worldPoint = pos,
                                                        localPoint = app.linkpoint.core.scene.Vec3.ZERO,
                                                        faceIndex = -1,
                                                        uv = app.linkpoint.core.scene.Vec3.ZERO,
                                                        isAvatar = false,
                                                        fullId = sceneObj.fullId ?: row.fullId,
                                                    ),
                                                    preferRadial = false,
                                                )
                                            }
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.GRIEF_GUARD_TRAY -> GriefGuardQuarantineTraySheet(
                                        panicShield = griefPanicShield,
                                        griefGuardState = griefGuardState,
                                        onSetPanicShieldActive = host::setGriefPanicShieldActive,
                                        onRestoreIncident = { targetId ->
                                            val _ = host.restoreGriefGuardIncident(targetId)
                                        },
                                        onPromotePermanent = { incident ->
                                            val _ = host.promoteGriefGuardIncidentPermanent(incident)
                                        },
                                        onReportAbuse = { incident ->
                                            activeTool = ActiveWorldTool.NONE
                                            host.openAbuseReportForIncident(incident)
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.GESTURES -> WorldGesturesSheet(
                                        host = host,
                                        onOpenManager = {
                                            activeTool = ActiveWorldTool.NONE
                                            onOpenMoreDestination("GESTURES")
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.TARGET_PICKER -> WorldTargetPickerSheet(
                                        host = host,
                                        onSelectTarget = { hit ->
                                            val targetId = hit.fullId ?: hit.obj.fullId
                                            if (!hit.isAvatar) {
                                                host.session.requestObjectProperties(hit.obj.localId, targetId)
                                            }
                                            activeTool = ActiveWorldTool.NONE
                                            openPick(hit)
                                        },
                                        onOpenAreaSearch = {
                                            activeTool = ActiveWorldTool.NONE
                                            val onOpenDockedPane = this@WorldModalToolSheetHost.onOpenDockedPane
                                            if (isSplitCockpitDocked && onOpenDockedPane != null) {
                                                onOpenDockedPane(SplitCockpitPane.OBJECTS)
                                            } else {
                                                onOpenMoreDestination("AREA_SEARCH")
                                            }
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    else -> Unit
                                }
                            }
                        }
                    }
                }

                if (!showSnapshotPreview && hudMenuOpen) {
                    WorldWornHudSheet(
                        host = host,
                        renderer = renderer,
                        ctx = ctx,
                        connectionState = connectionState,
                        surfaceViewHeightPx = surfaceViewRef?.height?.takeIf { it > 0 },
                        wornHuds = wornHuds,
                        visibleHudIds = visibleHudIds,
                        detachedSessionHuds = detachedSessionHuds,
                        hudGlobalScale = hudOverlayLayout.globalScale,
                        performHaptic = performHaptic,
                        onDetachedSessionHudsChanged = { detachedSessionHuds = it },
                        onSyncHudState = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
                            if (displayedHud == null) hudEditLayoutMode = false
                        },
                        onHideAllHuds = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudEditLayoutMode = false
                            hudMenuOpen = false
                        },
                        onOpenScaleAndPadding = {
                            openHudLayoutSettingsFromWornHudSheet(
                                setHudMenuOpen = { hudMenuOpen = it },
                                clearSelectedPick = { selectedPick = null },
                                setCamControlsExpanded = { camControlsExpanded = it },
                                setHudEditLayoutMode = { hudEditLayoutMode = it },
                                setActiveTool = { activeTool = it },
                                onOpenHudLayoutSettings = onOpenHudLayoutSettings,
                            )
                        },
                        onOpenHudMediaTarget = { mediaTarget ->
                            quickTouchBanner = null
                            selectedPick = null
                            quickBuyTarget = null
                            hudEditLayoutMode = false
                            activeTool = ActiveWorldTool.NONE
                            hudMenuOpen = false
                            sharedMediaTarget = mediaTarget
                        },
                        onStartEditingHud = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
                            hudEditLayoutMode = true
                            hudMenuOpen = false
                        },
                        loupeModeEnabled = hudLoupeModeEnabled,
                        macroRecordModeEnabled = hudMacroRecordModeEnabled,
                        onToggleLoupeMode = {
                            hudLoupeModeEnabled = !hudLoupeModeEnabled
                            if (hudLoupeModeEnabled) {
                                hudMenuOpen = false
                            }
                        },
                        onToggleMacroRecordMode = {
                            hudMacroRecordModeEnabled = !hudMacroRecordModeEnabled
                            if (hudMacroRecordModeEnabled) {
                                hudMenuOpen = false
                            }
                        },
                        onDismiss = { hudMenuOpen = false },
                    )
                }
            }
        }
    }
}

@Suppress("UNUSED_PARAMETER")
internal fun shouldShowLiveCaptionsOverlay(
    supported: Boolean,
    enabled: Boolean,
    voiceConnected: Boolean,
    hasTranscript: Boolean,
    zenMode: Boolean,
    camControlsExpanded: Boolean,
    hud2dEditLayoutMode: Boolean,
    activeToolPresentationMode: WorldToolPresentationMode,
): Boolean = supported &&
    enabled &&
    (voiceConnected || hasTranscript) &&
    !zenMode &&
    !camControlsExpanded &&
    activeToolPresentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT

internal fun shouldShowLiveCaptionsPlaceholder(
    supported: Boolean,
    zenMode: Boolean,
    camControlsExpanded: Boolean,
    hud2dEditLayoutMode: Boolean,
    activeToolPresentationMode: WorldToolPresentationMode,
    isOneHandedActive: Boolean = false,
): Boolean = hud2dEditLayoutMode &&
    supported &&
    !zenMode &&
    !isOneHandedActive &&
    !camControlsExpanded &&
    activeToolPresentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT

internal fun openHudLayoutSettingsFromWornHudSheet(
    setHudMenuOpen: (Boolean) -> Unit,
    clearSelectedPick: () -> Unit,
    setCamControlsExpanded: (Boolean) -> Unit,
    setHudEditLayoutMode: (Boolean) -> Unit,
    setActiveTool: (ActiveWorldTool) -> Unit,
    onOpenHudLayoutSettings: () -> Unit,
) {
    setHudMenuOpen(false)
    clearSelectedPick()
    setCamControlsExpanded(false)
    setHudEditLayoutMode(false)
    setActiveTool(ActiveWorldTool.NONE)
    onOpenHudLayoutSettings()
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.removeHudToolbarButton
import app.linkpoint.viewer.setHudToolbarDisplayMode
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.predictiveBackSheetPreview
import app.linkpoint.viewer.ui.lens.VisualLensHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Returns `true` when the floating bottom-end Cam/Fly/Posture action cluster has enough vertical
 * room between [hudTopClearanceDp] and [hudBottomClearanceDp] to render at least one full-height
 * touch target without colliding with the top-end Zen toggle or crushing controls below 48.dp.
 */
internal fun shouldShowWorldActionClusterForVerticalBudget(
    viewportHeightDp: Dp,
    hudTopClearanceDp: Dp,
    hudBottomClearanceDp: Dp,
    actionChipMinHeightDp: Dp = HUD_MIN_TOUCH_TARGET,
    hud2dEditLayoutMode: Boolean = false,
): Boolean {
    if (hud2dEditLayoutMode || viewportHeightDp <= 0.dp) return true
    val minRequiredHeight = actionChipMinHeightDp.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    return (viewportHeightDp - hudTopClearanceDp - hudBottomClearanceDp) >= minRequiredHeight
}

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
            val hasVerticalRoomForActionCluster = shouldShowWorldActionClusterForVerticalBudget(
                viewportHeightDp = maxHeight,
                hudTopClearanceDp = hudTopClearance,
                hudBottomClearanceDp = hudBottomClearance,
                actionChipMinHeightDp = actionChipMinHeight,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
            )
            val movementPadVisible = !zenMode && !imeVisible && showMovementPadForMode
            val actionClusterVisible = !zenMode && !imeVisible && hudVisibility.showActionCluster &&
                (isOneHandedActive || hasVerticalRoomForActionCluster)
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
                        WorldHud2dClusterSlot(
                            boxScope = boxScope,
                            metrics = metrics,
                            clusterId = Hud2dClusterId.MOVEMENT_PAD,
                            defaultAlignment = bottomSlots.movementPadAlignment,
                            defaultModeModifierProvider = { overlayMetrics ->
                                val baseHorizontalPad = LocalLinkpointDensity.current.screenPadding + extraHudPadH
                                val isBookConstrained = overlayMetrics.isConstrained &&
                                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                                val startPad = if (bottomSlots.movementPadHorizontalAlignment == Alignment.Start) {
                                    maxOf(baseHorizontalPad, sideToolbarStartClearance)
                                } else {
                                    baseHorizontalPad
                                }
                                val endPad = if (bottomSlots.movementPadHorizontalAlignment == Alignment.End) {
                                    if (isBookConstrained) {
                                        maxOf(baseHorizontalPad, sideToolbarEndClearance)
                                    } else {
                                        maxOf(baseHorizontalPad, trailingDrawerClearance, sideToolbarEndClearance)
                                    }
                                } else {
                                    baseHorizontalPad
                                }
                                Modifier.padding(
                                    start = startPad,
                                    end = endPad,
                                    top = LocalLinkpointDensity.current.cardPadding,
                                    bottom = hudBottomClearance,
                                )
                            },
                        ) { _ ->
                            if (showMovementPadForMode) {
                                WorldHudMovementPadContent(metrics)
                            } else {
                                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.MOVEMENT_PAD)
                            }
                        }
                    }

                    // Opposing bottom-corner clean cluster: Fly + Cam bottom-sheet trigger (+ Up/Down only while flying, HUD only when worn)
                    if ((hudVisibility.showActionCluster && hasVerticalRoomForActionCluster) || hud2dEditLayoutMode) {
                        WorldHud2dClusterSlot(
                            boxScope = boxScope,
                            metrics = metrics,
                            clusterId = Hud2dClusterId.ACTION_CLUSTER,
                            defaultAlignment = bottomSlots.camFlyAlignment,
                            defaultModeModifierProvider = { overlayMetrics ->
                                val baseHorizontalPad = LocalLinkpointDensity.current.screenPadding + extraHudPadH
                                val isBookConstrained = overlayMetrics.isConstrained &&
                                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                                val startPad = if (bottomSlots.camFlyHorizontalAlignment == Alignment.Start) {
                                    maxOf(baseHorizontalPad, sideToolbarStartClearance)
                                } else {
                                    baseHorizontalPad
                                }
                                val endPad = if (bottomSlots.camFlyHorizontalAlignment == Alignment.End) {
                                    if (isBookConstrained) {
                                        maxOf(baseHorizontalPad, sideToolbarEndClearance)
                                    } else {
                                        maxOf(baseHorizontalPad, trailingDrawerClearance, sideToolbarEndClearance)
                                    }
                                } else {
                                    baseHorizontalPad
                                }
                                Modifier.padding(
                                    start = startPad,
                                    end = endPad,
                                    top = LocalLinkpointDensity.current.cardPadding,
                                    bottom = hudBottomClearance,
                                )
                            },
                        ) { _ ->
                            if (hudVisibility.showActionCluster) {
                                WorldHudActionClusterContent(metrics)
                            } else {
                                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.ACTION_CLUSTER)
                            }
                        }
                    }
                }
            }

            val inlineHudScale = hudOverlayLayout.actionClusterScale
            val inlineFontScale = currentEffectiveFontScale()
            val inlineLargeTypeEnabled = LocalLargeTypeEnabled.current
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
                    isCompactPhone = isCompactPane,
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
                    centerBandWidth = resolveWorldInlineStripMaxWidthDp(inlineHudScale),
                    isOneHandedActive = isOneHandedActive,
                    measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
                    isTabletViewport = isTabletViewport,
                )
                val effectiveInlineViewportHeight = resolveWorldInlineEffectiveViewportHeightDp(
                    viewportHeightDp = maxHeight,
                    foldableSafePanes = foldableSafePanes,
                )
                val maxSafeInlineBottomPadding = (
                    effectiveInlineViewportHeight - resolveWorldInlineSafeBottomReserveDp(
                        hudScale = inlineHudScale,
                        fontScale = inlineFontScale,
                        largeTypeEnabled = inlineLargeTypeEnabled,
                    )
                    ).coerceAtLeast(0.dp)
                val measuredMacroStripHeightDp = if (macroStripHeightPx > 0) {
                    with(density) { macroStripHeightPx.toDp() }
                } else {
                    Dp.Unspecified
                }
                val effectiveMacroStripHeightDp = resolveWorldInlineMacroStripHeightDp(
                    measuredMacroStripHeightDp = measuredMacroStripHeightDp,
                    macroStripScale = hudOverlayLayout.macroStripScale,
                )
                val macroStripInDefaultSlot = defaultSlotOccupancy.isMacroStripOccupyingDefaultSlot(showMacroStrip)
                val inlineBottomPadding = resolveWorldInlineSubViewBottomPadding(
                    baseBottomCenterPadding = baseInlineBottomPadding,
                    isSeated = isSeated,
                    hudMacroStripVisible = macroStripInDefaultSlot,
                    macroStripBottomPadding = bottomCenterBandBottomPadding,
                    macroStripHeight = effectiveMacroStripHeightDp,
                ).coerceAtMost(maxSafeInlineBottomPadding)
                val effectiveInlineTopClearance = resolveWorldInlineTopClearance(
                    hudTopClearance = hudTopClearance,
                    minimapTopClearance = minimapClearance.minimapTopClearance,
                    activeTopBannerHeightDp = activeTopBannerHeightDp,
                    minimapVisible = defaultSlotOccupancy.isMinimapOccupyingDefaultSlot(miniMapState.visible),
                    minimapHeightDp = minimapClearance.minimapBudget.totalHeightDp,
                )
                val availableInlineVerticalClearance = computeWorldInlineAvailableVerticalClearance(
                    viewportHeightDp = effectiveInlineViewportHeight,
                    topClearanceDp = resolveWorldInlineEffectiveTopClearanceDp(
                        topClearanceDp = effectiveInlineTopClearance,
                        foldableSafePanes = foldableSafePanes,
                    ),
                    inlineBottomPaddingDp = inlineBottomPadding,
                )
                val hasInlineVerticalClearance = hasWorldInlineOverlayVerticalClearance(
                    availableVerticalClearanceDp = availableInlineVerticalClearance,
                    hudScale = inlineHudScale,
                    fontScale = inlineFontScale,
                    largeTypeEnabled = inlineLargeTypeEnabled,
                )
                val gfxStripMode = resolveWorldInlineGfxStripMode(
                    availableVerticalClearanceDp = availableInlineVerticalClearance,
                    hudScale = inlineHudScale,
                    fontScale = inlineFontScale,
                    largeTypeEnabled = inlineLargeTypeEnabled,
                )
                val visible = !isCompactWorldOverlayViewport(maxWidth, maxHeight) &&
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
                        hudMacroStripVisible = macroStripInDefaultSlot,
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
                    horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive),
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "world_inline_subview_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) { overlayMetrics ->
                    val isBookConstrained = overlayMetrics.isConstrained &&
                        overlayMetrics.postureKind == DevicePostureKind.BOOK
                    val (inlineStartPad, inlineEndPad) = computeWorldInlineSubViewHorizontalPadding(
                        baseHorizontalPad = LocalLinkpointDensity.current.screenPadding + extraHudPadH,
                        sideToolbarStartClearance = sideToolbarStartClearance,
                        sideToolbarEndClearance = sideToolbarEndClearance,
                        trailingDrawerClearance = trailingDrawerClearance,
                        isBookConstrained = isBookConstrained,
                    )
                    val isTabletopConstrained = overlayMetrics.isConstrained &&
                        overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                    val effectiveInlineBottomPadding = clampTabletopOverlayBottomPaddingDp(
                        bottomPaddingDp = resolvedInlineLayout.inlineBottomPadding,
                        paneHeightDp = overlayMetrics.paneHeightDp,
                        isTabletopConstrained = isTabletopConstrained,
                    )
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
                        hudScale = inlineHudScale,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = inlineStartPad,
                                end = inlineEndPad,
                                bottom = effectiveInlineBottomPadding,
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
                        host = host,
                        deviceTier = deviceTier,
                        memoryBudgetProfile = host.memoryBudgetProfile,
                        filamentApiPreference = filamentGraphicsApi,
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
                        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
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
            val showChatBarInDefaultSlot = defaultSlotOccupancy.isChatBarOccupyingDefaultSlot(showChatBarContent)
            if (showLiveCaptionsOverlay || showLiveCaptionsPlaceholder) {
                val chatClusterHeightDp = if (showChatBarInDefaultSlot) {
                    hud2dClusterSizesDp[Hud2dClusterId.CHAT_BAR]?.second?.dp ?: 0.dp
                } else {
                    0.dp
                }
                val captionBottomPadding = computePromotedVoiceCaptionBottomPadding(
                    showChatBar = showChatBarInDefaultSlot,
                    chatBarMinHeight = chatBarMinHeight,
                    measuredChatBarHeight = if (showChatBarInDefaultSlot) {
                        with(density) { chatInputBarHeightPxState.intValue.toDp() }
                    } else {
                        0.dp
                    },
                    measuredChatClusterHeight = chatClusterHeightDp,
                    extraHudBottomPadding = extraHudPadBottom,
                )
                WorldHud2dClusterSlot(
                    boxScope = boxScope,
                    metrics = metrics,
                    clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                    defaultAlignment = Alignment.BottomCenter,
                    hingeSafeVerticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    hingePaneTestTag = "world_voice_captions_hinge_pane",
                    defaultModeModifierProvider = {
                        Modifier.padding(
                            start = voiceCaptionsBottomLayout.startPaddingDp,
                            end = voiceCaptionsBottomLayout.endPaddingDp,
                            bottom = maxOf(voiceCaptionsBottomLayout.bottomPaddingDp, captionBottomPadding),
                        )
                    },
                ) { overlayMetrics ->
                    val isDefaultCaptionsSlot = !resolved2dClusterPlacements.containsKey(Hud2dClusterId.VOICE_CAPTIONS)
                    val baseCaptionsMaxWidth = if (isDefaultCaptionsSlot) {
                        voiceCaptionsBottomLayout.maxWidthDp
                    } else {
                        VOICE_CAPTIONS_DEFAULT_MAX_WIDTH *
                            app.linkpoint.viewer.data.HudOverlayLayoutSettings.clampClusterScale(hudOverlayLayout.voiceCaptionsScale)
                    }
                    val effectiveCaptionsMaxWidth = if (
                        overlayMetrics.isConstrained &&
                        overlayMetrics.postureKind == DevicePostureKind.BOOK
                    ) {
                        minOf(
                            baseCaptionsMaxWidth,
                            (overlayMetrics.paneWidthDp - voiceCaptionsBottomLayout.startPaddingDp - voiceCaptionsBottomLayout.endPaddingDp)
                                .coerceAtLeast(0.dp),
                        )
                    } else {
                        baseCaptionsMaxWidth
                    }
                    if (showLiveCaptionsOverlay) {
                        DisposableEffect(Unit) {
                            onDispose {
                                liveCaptionHeightPxState.intValue = 0
                                liveCaptionOffsetPxState.intValue = 0
                            }
                        }
                        val positionedSpeakerIds = rememberPositionedVoiceSpeakerIds(
                            projectedWorldLabelsFlow = renderer.projectedWorldLabels,
                            radarBlipsFlow = host.soundController.radarBlips,
                            showVoiceCaptionBubbles = effectiveShowVoiceCaptionBubbles,
                            showEdgeVoiceCaptionPills = effectiveShowEdgeVoiceCaptionPills,
                        )
                        VoiceLiveCaptionOverlay(
                            host = host,
                            scale = hudOverlayLayout.voiceCaptionsScale,
                            maxWidth = effectiveCaptionsMaxWidth,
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
            val worldSnackbarBottomClearanceState =
                app.linkpoint.viewer.ui.components.LocalWorldSnackbarBottomClearanceState.current
            val chatBarBottomSpacingDp = LocalLinkpointDensity.current.compactSpacing
            val measuredChatBarHeightDp = if (chatInputBarHeightPxState.intValue > 0) {
                with(density) { chatInputBarHeightPxState.intValue.toDp() }
            } else {
                chatBarMinHeight
            }
            val reportedWorldSnackbarBottomClearanceDp = if (showChatBarContent && !imeVisible) {
                chatBarBottomSpacingDp + extraHudPadBottom + measuredChatBarHeightDp
            } else {
                0.dp
            }
            LaunchedEffect(worldSnackbarBottomClearanceState, reportedWorldSnackbarBottomClearanceDp) {
                worldSnackbarBottomClearanceState?.clearanceDp = reportedWorldSnackbarBottomClearanceDp
            }
            DisposableEffect(worldSnackbarBottomClearanceState) {
                onDispose {
                    worldSnackbarBottomClearanceState?.clearanceDp = 0.dp
                }
            }
            if (showChatBarContent || (!zenMode && hud2dEditLayoutMode)) {
                WorldHud2dClusterSlot(
                    boxScope = boxScope,
                    metrics = metrics,
                    clusterId = Hud2dClusterId.CHAT_BAR,
                    defaultAlignment = Alignment.BottomCenter,
                    hingeSafeVerticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    hingePaneTestTag = "world_chat_bar_hinge_pane",
                    modifierProvider = { overlayMetrics ->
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
                        Modifier.widthIn(max = effectiveChatBarMaxWidth)
                    },
                    defaultModeModifierProvider = { overlayMetrics ->
                        val isBookConstrained = overlayMetrics.isConstrained &&
                            overlayMetrics.postureKind == DevicePostureKind.BOOK
                        val baseChatPad = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH
                        Modifier.padding(
                            start = if (isBookConstrained) baseChatPad else maxOf(baseChatPad, sideToolbarStartClearance),
                            end = maxOf(baseChatPad, sideToolbarEndClearance),
                            top = LocalLinkpointDensity.current.compactSpacing,
                            bottom = LocalLinkpointDensity.current.compactSpacing + extraHudPadBottom,
                        )
                    },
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
                                    commandPaletteStartVoice = true
                                    openTool(ActiveWorldTool.COMMAND_PALETTE)
                                },
                                recessed = hudEditLayoutMode,
                                suppressAccessoryStrips = hud2dEditLayoutMode || isOneHandedActive,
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
                    if (next) enterHudEditLayoutMode() else exitHudEditLayoutMode()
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
                toolbarLayout = hudToolbarLayout,
                toolbarActiveIndicators = HudToolbarActiveIndicators(
                    activeTool = activeTool,
                    camControlsExpanded = camControlsExpanded,
                    isSeated = isSeated,
                    isFlying = isFlying,
                    hasVisibleWornHuds = visibleHudIds.isNotEmpty(),
                    miniMapVisible = miniMapState.visible,
                    aoEnabled = aoRuntime.enabled,
                    poserEnabled = avatarPoseState.enabled,
                ),
                onDispatchToolbarAction = { actionId ->
                    dispatchHudToolbarCatalogAction(
                        actionId = actionId,
                        host = host,
                        onOpenMoreDestination = onOpenMoreDestination,
                        onOpenWorldMap = onOpenWorldMap,
                        onToggleWorldTool = { tool ->
                            if (activeTool == tool) {
                                activeTool = ActiveWorldTool.NONE
                            } else {
                                openTool(tool)
                            }
                        },
                        onToggleCameraControls = { setCameraControlsExpanded(!camControlsExpanded) },
                        onToggleFly = {
                            if (host.session.state.value == ConnectionState.CONNECTED) {
                                host.session.setFlying(!host.session.isFlying.value)
                            }
                        },
                        onToggleSit = {
                            if (host.session.state.value == ConnectionState.CONNECTED) {
                                val _ = host.session.sitOnGround()
                            }
                        },
                        onOpenHudMenu = { hudMenuOpen = true },
                    )
                },
                onRemoveToolbarButton = { edge, actionId -> host.removeHudToolbarButton(edge, actionId) },
                onChangeToolbarDisplayMode = { edge, mode -> host.setHudToolbarDisplayMode(edge, mode) },
                onOpenToolbarButtonsPicker = { edge -> toolbarButtonsPickerEdge = edge },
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
                compactDpadToolbar = shouldUseCompactDpadToolbar(if (foldableSafePanes.isTabletopConstrained) foldableSafePanes.bottomPaneHeightDp else maxHeight),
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
                isSeated = isSeated,
                scriptControls = scriptControls,
                vehicleCockpitState = vehicleCockpitState,
                vehicleTelemetry = currentVehicleTelemetrySnapshot(),
                regionBorderGuard = regionBorderGuard,
                onToggleVehicleThrottleLatch = ::toggleVehicleThrottleLatch,
                onPulseVehicleGearStep = ::pulseForwardStep,
                onStopVehicleThrottle = ::stopVehicleThrottle,
                onToggleVehicleThrottleMode = ::toggleVehicleThrottleMode,
                onNudgeVehicleSteeringTrim = ::nudgeVehicleSteeringTrim,
                onCenterVehicleSteeringTrim = ::centerVehicleSteeringTrim,
                onToggleVehicleAutoSlow = ::toggleVehicleAutoSlow,
                onSetVehiclePreferStandardPad = ::setVehiclePreferStandardPad,
                onReleaseVehicleScriptControls = ::releaseScriptControlsWithHaptic,
            )
        }
    }
}

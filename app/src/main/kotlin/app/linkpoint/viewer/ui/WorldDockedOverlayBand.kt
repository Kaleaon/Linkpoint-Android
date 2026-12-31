package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter
import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.worldtools.R as WorldToolsR

@Composable
internal fun WorldScreenState.WorldDockedOverlayBand(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
) {
    val currentState by rememberUpdatedState(this)
    val currentMetrics by rememberUpdatedState(metrics)
    val dockedToolContent = remember {
        movableContentOf {
            currentState.WorldDockedToolContent(currentMetrics)
        }
    }
    val hoistDockedTool = shouldHoistDesktopDockedTool(
        hasOverlayBridge = desktopDockedToolOverlayBridge != null,
        isDesktopFloatersActive = isDesktopFloatersActive,
        dockedTrailingDrawerActive = metrics.dockedTrailingDrawerActive,
        zenMode = zenMode,
    )
    val hoistedHorizontalEdge = HUD_DOCKED_SIDE_DRAWER_MARGIN + metrics.extraHudPadH
    val hoistedBottomMargin = HUD_DOCKED_SIDE_DRAWER_MARGIN + metrics.extraHudPadBottom
    val hoistedStartPadding = if (activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded) {
        hoistedHorizontalEdge
    } else {
        0.dp
    }
    val hoistedBounds = if (hoistDockedTool) {
        DesktopDockedToolDrawerBounds(
            topPaddingDp = metrics.dockedHostLayout.topClearanceDp,
            endPaddingDp = hoistedHorizontalEdge,
            bottomPaddingDp = hoistedBottomMargin,
            startPaddingDp = hoistedStartPadding,
            widthDp = metrics.dockedHostLayout.widthDp,
            maxHeightDp = metrics.dockedHostLayout.maxHeightDp,
        )
    } else {
        null
    }
    SyncHoistedDesktopDockedToolBridge(
        bridge = desktopDockedToolOverlayBridge,
        hoistActive = hoistDockedTool,
        drawerBounds = hoistedBounds,
        content = if (hoistDockedTool) dockedToolContent else null,
    )
    with(boxScope) {
        with(metrics) {
            val dockedBottomSheetActive = dockedViewportHostActive && !dockedTrailingDrawerActive
            if (
                shouldShowWorldDockedOverlayBand(
                    zenMode = zenMode,
                    showArPassthroughHud = showArPassthroughHud,
                    hud2dEditLayoutMode = hud2dEditLayoutMode,
                    isHidingCaptureOverlaysForSnapshot = isHidingCaptureOverlaysForSnapshot,
                    showSnapshotPreview = showSnapshotPreview,
                    capturing360 = capturing360,
                    isSeated = isSeated,
                    hasQuickTouchBanner = banner != null,
                    hasSelectedPick = pick != null,
                    dockedViewportHostActive = dockedViewportHostActive,
                )
            ) {
                val showBottomCenterBand = isSeated || banner != null || pick != null || dockedBottomSheetActive
                if (showBottomCenterBand) {
                    WorldDockedBottomCenterColumn(
                        boxScope = boxScope,
                        metrics = metrics,
                        dockedBottomSheetActive = dockedBottomSheetActive,
                        dockedToolContent = dockedToolContent,
                    )
                }

                if (dockedTrailingDrawerActive && !hoistDockedTool) {
                    HingeSafeOverlayFrame(
                        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                        paneContentAlignment = Alignment.TopEnd,
                        paneTestTag = "world_docked_trailing_drawer_hinge_pane",
                        modifier = Modifier.fillMaxSize(),
                    ) { overlayMetrics ->
                        val horizontalEdge = HUD_DOCKED_SIDE_DRAWER_MARGIN + extraHudPadH
                        val bottomMargin = HUD_DOCKED_SIDE_DRAWER_MARGIN + extraHudPadBottom
                        val drawerWidthDp = if (
                            overlayMetrics.isConstrained &&
                            overlayMetrics.postureKind == DevicePostureKind.BOOK
                        ) {
                            minOf(
                                dockedHostLayout.widthDp,
                                (overlayMetrics.paneWidthDp - horizontalEdge * 2).coerceAtLeast(0.dp),
                            )
                        } else {
                            dockedHostLayout.widthDp
                        }
                        val drawerTopClearanceDp = if (
                            overlayMetrics.isConstrained &&
                            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                        ) {
                            minOf(dockedHostLayout.topClearanceDp, HUD_DOCKED_SIDE_DRAWER_MARGIN)
                        } else {
                            dockedHostLayout.topClearanceDp
                        }
                        val drawerMaxHeightDp = if (
                            overlayMetrics.isConstrained &&
                            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                        ) {
                            minOf(
                                dockedHostLayout.maxHeightDp,
                                (overlayMetrics.paneHeightDp - drawerTopClearanceDp - bottomMargin).coerceAtLeast(0.dp),
                            )
                        } else {
                            dockedHostLayout.maxHeightDp
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(
                                    top = drawerTopClearanceDp,
                                    end = horizontalEdge,
                                    bottom = bottomMargin,
                                    start = if (activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded) {
                                        horizontalEdge
                                    } else {
                                        0.dp
                                    },
                                )
                                .width(drawerWidthDp)
                                .heightIn(max = drawerMaxHeightDp)
                                .testTag("world_docked_trailing_drawer_slot"),
                            contentAlignment = Alignment.TopEnd,
                        ) {
                            dockedToolContent()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldScreenState.WorldDockedBottomCenterColumn(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    dockedBottomSheetActive: Boolean,
    dockedToolContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    with(boxScope) {
        with(metrics) {
            HingeSafeOverlayFrame(
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                horizontalAnchor = if (dockedTrailingDrawerActive) {
                    HingeSafeOverlayHorizontalAnchor.LEADING
                } else {
                    HingeSafeOverlayHorizontalAnchor.TRAILING
                },
                paneContentAlignment = Alignment.BottomCenter,
                paneTestTag = "world_docked_bottom_center_hinge_pane",
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                val startPadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
                val endPadding = if (
                    overlayMetrics.isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                ) {
                    startPadding
                } else {
                    maxOf(startPadding, trailingDrawerClearance)
                }
                val baseMaxWidth = if (dockedBottomSheetActive) dockedHostLayout.widthDp else 480.dp
                val effectiveMaxWidth = if (
                    overlayMetrics.isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                ) {
                    minOf(baseMaxWidth, (overlayMetrics.paneWidthDp - startPadding - endPadding).coerceAtLeast(0.dp))
                } else {
                    baseMaxWidth
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = startPadding,
                            end = endPadding,
                            top = LocalLinkpointDensity.current.cardPadding,
                            bottom = if (pick != null || dockedBottomSheetActive) LocalLinkpointDensity.current.cardPadding else bottomCenterBandBottomPadding,
                        )
                        .widthIn(max = effectiveMaxWidth)
                        .fillMaxWidth()
                        .testTag("world_docked_bottom_center_column"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    if (isSeated) {
                        val standLockedState = stringResource(WorldToolsR.string.world_rlva_locked_state)
                        val standButtonColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
                        val look = LocalLinkpointLook.current
                        ThemedButton(
                            enabled = isStandUpButtonEnabled(
                                isConnected = isConnected,
                                rlvaCanUnsit = rlvaCanUnsit,
                                inputEnabled = !anyOverlayOpen,
                            ),
                            onClick = {
                                if (!anyOverlayOpen && host.session.state.value == ConnectionState.CONNECTED && host.session.standUp()) {
                                    performHaptic(HapticEffect.CONFIRM)
                                }
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = standButtonColors.container,
                                contentColor = standButtonColors.content,
                            ),
                            border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
                                null
                            } else {
                                look.borderStroke(
                                    cs.hudOverlayBorderColor(
                                        look = look,
                                        baseColor = cs.tertiary,
                                        surfaceBackground = standButtonColors.container,
                                    ),
                                )
                            },
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 128.dp, minHeight = 48.dp)
                                .semantics {
                                    if (!rlvaCanUnsit) {
                                        stateDescription = standLockedState
                                    }
                                }
                                .testTag("world_stand_up_button"),
                            variant = ThemedButtonVariant.TONAL,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Avatar.SitTarget,
                                contentDescription = null,
                                modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                            )
                            Text(stringResource(R.string.world_world_action_stand), style = MaterialTheme.typography.titleSmall)
                        }
                    }

                    if (buildFaceDropperActive && activeTool == ActiveWorldTool.BUILD_STUDIO) {
                        BuildStudioFaceDropperBar(
                            onCancel = {
                                buildFaceDropperActive = false
                                buildFaceDropperPreviousDetent?.let { prev ->
                                    dockedDetent = prev
                                    if (prev != DockedViewportDetent.PEEK) {
                                        lastNonPeekDetent = prev
                                    }
                                }
                                buildFaceDropperPreviousDetent = null
                            },
                        )
                    }

                    if (banner != null && pick == null) {
                        WorldQuickTouchBanner(
                            message = banner.second,
                            onOpenMenu = {
                                quickTouchBanner = null
                                openPick(banner.first)
                            },
                        )
                    }

                    if (pick != null && selectedPickPresentation == WorldPickPresentation.ACTION_SHEET) {
                        val complexityReport = pick.fullId?.let { nearbyAvatarComplexity[it] ?: renderer.avatarComplexityOf(it) }
                        WorldActionSheet(
                            host = host,
                            hit = pick,
                            avatarComplexity = complexityReport,
                            onFocusCamera = { target ->
                                renderer.cameraRig.focusOn(target)
                                selectedPick = null
                            },
                            onOpenBuildStudio = { targetHit, tab ->
                                buildEditLinkedMode = false
                                val resolvedObj = host.session.scene.linksetRoot(targetHit.obj) ?: targetHit.obj
                                val resolvedHit = if (resolvedObj.localId == targetHit.obj.localId) {
                                    targetHit
                                } else {
                                    targetHit.copy(obj = resolvedObj, fullId = resolvedObj.fullId, faceIndex = -1)
                                }
                                buildStudioTarget = resolvedHit to tab
                                buildMultiSelectedIds = listOf(resolvedObj.localId)
                                if (resolvedObj.localId != targetHit.obj.localId) {
                                    val _ = runConnectedSessionAction(host.session) {
                                        host.session.inspectObject(resolvedObj.localId)
                                    }
                                }
                                openTool(ActiveWorldTool.BUILD_STUDIO)
                            },
                            onOpenSharedMedia = { targetHit, faceIndex ->
                                selectedPick = null
                                sharedMediaTarget = SharedMediaTarget(hit = targetHit, faceIndex = faceIndex)
                            },
                            onScanSign = { targetHit ->
                                selectedPick = null
                                val targetId = targetHit.fullId ?: targetHit.obj.fullId
                                val props = targetId?.let { host.session.objectProperties.value[it] }
                                    ?: host.session.objectPropertiesFor(targetHit.obj.localId, targetId)
                                val label = props?.name?.takeIf { it.isNotBlank() }
                                    ?: targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                                    ?: ctx.getString(InventoryR.string.world_unnamed_object)
                                visualLensTarget = VisualLensSessionTarget.PrimSign(
                                    hit = targetHit,
                                    displayName = label,
                                    faceIndex = targetHit.faceIndex.coerceAtLeast(0),
                                )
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
                            onViewInAr = { targetHit, displayName, landImpact ->
                                val targetId = targetHit.fullId ?: targetHit.obj.fullId
                                val liveObj = if (!targetHit.isAvatar && targetId != null) {
                                    host.session.scene.findByFullId(targetId) ?: targetHit.obj
                                } else {
                                    targetHit.obj
                                }
                                // Pause WorldRenderer and release any ARCore camera claim before
                                // opening the modal AR spatial inspector.
                                renderer.setArCorePassthroughConfig(
                                    enabled = false,
                                    liveLightMatchEnabled = false,
                                )
                                renderer.stop()
                                arSpatialInspectorSubject = ArSpatialSubjectAdapter.fromWorldObject(
                                    scene = host.session.scene,
                                    targetObject = liveObj,
                                    title = displayName,
                                    landImpact = landImpact,
                                )
                            },
                            onDismiss = { selectedPick = null },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (dockedBottomSheetActive) {
                        dockedToolContent()
                    }
                }
            }
        }
    }
}

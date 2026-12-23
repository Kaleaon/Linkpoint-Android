package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter

@Composable
internal fun WorldScreenState.WorldDockedOverlayBand(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    with(boxScope) {
        with(metrics) {
            val keypadActive = LocalKeypadMode.current.isKeypadActive
            if (!zenMode && (isSeated || banner != null || pick != null || dockedViewportHostActive)) {
                val bottomCenterBandBottomPadding = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = shouldShowWorldMovementPadOverlay(
                        showMovementPadSetting = hudVisibility.showMovementPad,
                        keypadActive = keypadActive,
                        hud2dEditLayoutMode = hud2dEditLayoutMode,
                    ),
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
                )
                val dockedBottomSheetActive = dockedViewportHostActive && !dockedTrailingDrawerActive
                val showBottomCenterBand = isSeated || banner != null || pick != null || dockedBottomSheetActive
                if (showBottomCenterBand) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = 12.dp,
                                end = if (dockedTrailingDrawerActive) maxOf(12.dp, trailingDrawerClearance) else 12.dp,
                                top = 12.dp,
                                bottom = if (pick != null || dockedBottomSheetActive) 12.dp else bottomCenterBandBottomPadding,
                            )
                            .widthIn(max = if (dockedBottomSheetActive) dockedHostLayout.widthDp else 480.dp)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        if (isSeated) {
                            val standLockedState = stringResource(R.string.world_rlva_locked_state)
                            val standButtonColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
                            ThemedButton(
                                enabled = isStandUpButtonEnabled(
                                    isConnected = isConnected,
                                    rlvaCanUnsit = rlvaCanUnsit,
                                ),
                                onClick = {
                                    if (host.session.state.value == ConnectionState.CONNECTED && host.session.standUp()) {
                                        performHaptic(HapticEffect.CONFIRM)
                                    }
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = standButtonColors.container,
                                    contentColor = standButtonColors.content,
                                ),
                                border = LocalLinkpointLook.current.borderStroke(cs.tertiary.copy(alpha = 0.7f)),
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
                                    imageVector = Icons.Filled.EventSeat,
                                    contentDescription = null,
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                                Text(stringResource(R.string.world_world_action_stand), style = MaterialTheme.typography.titleSmall)
                            }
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
                                        ?: ctx.getString(R.string.world_unnamed_object)
                                    visualLensTarget = VisualLensSessionTarget.PrimSign(
                                        hit = targetHit,
                                        displayName = label,
                                        faceIndex = targetHit.faceIndex.coerceAtLeast(0),
                                    )
                                },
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
                            WorldDockedToolContent(metrics)
                        }
                    }
                }

                if (dockedTrailingDrawerActive) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(
                                top = dockedHostLayout.topClearanceDp,
                                end = HUD_DOCKED_SIDE_DRAWER_MARGIN + extraHudPadH,
                                bottom = HUD_DOCKED_SIDE_DRAWER_MARGIN + extraHudPadBottom,
                                start = if (activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded) {
                                    HUD_DOCKED_SIDE_DRAWER_MARGIN + extraHudPadH
                                } else {
                                    0.dp
                                },
                            )
                            .width(dockedHostLayout.widthDp)
                            .heightIn(max = dockedHostLayout.maxHeightDp)
                            .testTag("world_docked_trailing_drawer_slot"),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        WorldDockedToolContent(metrics)
                    }
                }
            }
        }
    }
}

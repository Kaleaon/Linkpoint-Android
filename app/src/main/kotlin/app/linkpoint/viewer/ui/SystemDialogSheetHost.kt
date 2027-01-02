package app.linkpoint.viewer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ProvideModalTransitionAudioScope
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedSheetDragHandle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberModalTransitionAudioController
import app.linkpoint.viewer.ui.components.resolveViewportOverlayAccentBorder
import app.linkpoint.viewer.ui.components.themedDashedBorder
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Compact, non-blocking floating chip overlay for Auto-Pilot status so active walking/following
 * never compresses the 3D Filament viewport height.
 */
@Composable
fun AutoPilotFloatingChip(
    autoPilot: AutoPilotState,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (autoPilot is AutoPilotState.Idle) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bannerColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
    val label = when (autoPilot) {
        is AutoPilotState.Following ->
            stringResource(
                R.string.autopilot_following_status,
                autoPilot.targetName,
                LocaleFormatters.formatMeters(autoPilot.distanceMeters),
            )

        is AutoPilotState.WalkingTo ->
            stringResource(
                R.string.autopilot_walking_status,
                autoPilot.label,
                LocaleFormatters.formatMeters(autoPilot.distanceMeters),
            )

        AutoPilotState.Idle -> ""
    }
    ThemedSurface(
        modifier = modifier
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .widthIn(max = 420.dp)
            .testTag("autopilot_status_banner"),
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = look.chipShape,
        containerColor = bannerColors.container,
        contentColor = bannerColors.content,
        border = resolveViewportOverlayAccentBorder(look, cs.primary),
    ) {
        Row(
            modifier = Modifier.padding(
                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                end = LocalLinkpointDensity.current.compactSpacing,
                top = LocalLinkpointDensity.current.microSpacing,
                bottom = LocalLinkpointDensity.current.microSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Avatar.Walk,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ThemedButton(
                onClick = onStop,
                variant = ThemedButtonVariant.TONAL,
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.screenPadding,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("autopilot_stop_button"),
            ) {
                Icon(LinkpointIcons.Media.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.social_people_stop))
            }
        }
    }
}

/**
 * Single bottom-aligned overlay host consolidating all six Second Life system moments without
 * shifting or shrinking the 3D Filament viewport.
 */
@Composable
fun SystemDialogSheetHost(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    isZen: Boolean = false,
    renderPaymentModal: @Composable (PaymentTarget) -> Unit = { target ->
        LindenPaymentModal(
            host = host,
            target = target,
            onDismiss = host::dismissPaymentModal,
        )
    },
) {
    val session = host.session
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    var reconnectingNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isConnected) {
        if (isConnected) reconnectingNotice = null
    }
    val onDisconnected: (String) -> Unit = { reconnectingNotice = it }
    val scriptPermissions by session.scriptPermissions.collectAsStateWithLifecycle()
    val experiencePermissions by session.experiencePermissions.collectAsStateWithLifecycle()
    val notifications by session.notifications.collectAsStateWithLifecycle()
    val offers by session.offers.collectAsStateWithLifecycle()
    val dialogs by session.dialogs.collectAsStateWithLifecycle()
    val scriptDialogMacroReplay by session.scriptDialogMacroReplay.collectAsStateWithLifecycle()
    val doNotDisturb by session.doNotDisturb.collectAsStateWithLifecycle()
    val paymentTarget by host.paymentTarget.collectAsStateWithLifecycle()
    val regionRestartState by session.regionRestartState.collectAsStateWithLifecycle()
    val favoriteLandmarks by session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by session.allLandmarks.collectAsStateWithLifecycle()
    val inventory by session.inventory.collectAsStateWithLifecycle()
    val ignoredSimulatorAlerts by host.ignoredSimulatorAlerts.collectAsStateWithLifecycle()
    val suppressedAlertKeys = remember(ignoredSimulatorAlerts) {
        ignoredSimulatorAlerts.mapTo(HashSet()) { it.alertKey }
    }

    val queue = remember(
        scriptPermissions,
        experiencePermissions,
        notifications,
        offers,
        paymentTarget,
        dialogs,
        doNotDisturb,
        isZen,
        suppressedAlertKeys,
    ) {
        SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = scriptPermissions,
            notifications = notifications,
            offers = offers,
            paymentTarget = paymentTarget,
            dialogs = dialogs,
            doNotDisturb = doNotDisturb,
            isZen = isZen,
            experiencePermissions = experiencePermissions,
            suppressedAlertKeys = suppressedAlertKeys,
        )
    }

    val active = queue.firstOrNull()
    if (active == null) {
        if (scriptDialogMacroReplay is ScriptDialogMacroReplayState.Running) {
            val horizontalPad = LocalLinkpointDensity.current.screenPadding
            val verticalPad = LocalLinkpointDensity.current.menuItemVerticalPadding
            val shellOverlayBottomDp = LocalShellOverlayInsets.current.calculateBottomPadding()
            val leadingPaneBottomDockOnly = LocalShellLeadingPaneBottomDock.current
            HingeSafeOverlayFrame(
                modifier = modifier,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                paneContentAlignment = Alignment.BottomCenter,
                paneTestTag = "system_dialog_macro_replay_hinge_pane",
            ) { overlayMetrics ->
                val effectiveShellOverlayBottomDp = resolveSystemDialogShellOverlayBottomDp(
                    shellOverlayBottomDp = shellOverlayBottomDp,
                    leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
                    isConstrained = overlayMetrics.isConstrained,
                    postureKind = overlayMetrics.postureKind,
                    isRelocatedAboveHinge = overlayMetrics.isRelocatedAboveHinge,
                )
                val effectiveMaxWidth = if (overlayMetrics.isConstrained) {
                    minOf(
                        560.dp,
                        (overlayMetrics.paneWidthDp - horizontalPad * 2).coerceAtLeast(0.dp),
                    )
                } else {
                    560.dp
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .safeBottomBarOrImePadding()
                        .padding(bottom = effectiveShellOverlayBottomDp)
                        .padding(horizontal = horizontalPad, vertical = verticalPad),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    ScriptDialogMacroReplayBanner(
                        replayState = scriptDialogMacroReplay,
                        onCancel = { session.cancelScriptDialogMacroReplay() },
                        onDismissStatus = { session.clearScriptDialogMacroReplayStatus() },
                        modifier = Modifier.widthIn(max = effectiveMaxWidth),
                    )
                }
            }
        }
        return
    }
    val queueSize = queue.size

    when (active) {
        is SystemDialogMoment.CautionScriptPermission -> {
            val cautionObjectLabel = active.prompt.objectName.ifBlank {
                stringResource(R.string.system_dialog_scripted_object_fallback)
            }
            ScriptCautionModal(
                prompt = active.prompt,
                isConnected = isConnected,
                onDeny = {
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        session.answerScriptPermission(active.prompt, grant = false)
                    }
                },
                onGrant = {
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        session.answerScriptPermission(active.prompt, grant = true)
                    }
                },
                onIgnore = {
                    session.ignoreScriptPermission(active.prompt)
                },
                onBlockObject = {
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        session.muteEntity(active.prompt.taskId, cautionObjectLabel, isObject = true)
                    }
                },
            )
        }

        is SystemDialogMoment.PaymentPrompt -> {
            renderPaymentModal(active.target)
        }

        is SystemDialogMoment.RegionRestartAlert -> {
            LaunchedEffect(isConnected, active.record.id) {
                if (isConnected && favoriteLandmarks.isEmpty() && allLandmarks.isEmpty()) {
                    val _ = runConnectedSessionAction(session) {
                        session.loadPlacesFolders()
                    }
                }
            }
            val landmarkFallbackName = stringResource(R.string.region_restart_landmark_fallback_name)
            val landmarks = remember(favoriteLandmarks, allLandmarks, inventory, landmarkFallbackName) {
                buildRestartLandmarkOptions(
                    favorites = favoriteLandmarks,
                    allLandmarks = allLandmarks,
                    inventory = inventory,
                    fallbackName = landmarkFallbackName,
                )
            }
            val matchedRestart = regionRestartState?.takeIf { it.notificationId == active.record.id }
                ?: regionRestartState
            RegionRestartSheetContent(
                record = active.record,
                restartState = matchedRestart,
                landmarks = landmarks,
                isConnected = isConnected,
                reconnectingNotice = reconnectingNotice,
                queueSize = queueSize,
                onTeleportToLandmark = { option ->
                    if (runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                            session.teleportToLandmark(option.assetId, option.name)
                        }
                    ) {
                        session.markNotificationRead(active.record.id)
                    }
                },
                onTeleportHome = {
                    if (runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                            session.teleportHome()
                        }
                    ) {
                        session.markNotificationRead(active.record.id)
                    }
                },
                onStay = { session.markNotificationRead(active.record.id) },
                onDismiss = { session.dismissNotification(active.record.id) },
                onClose = { session.markNotificationRead(active.record.id) },
                modifier = modifier,
            )
        }

        is SystemDialogMoment.TeleportOffer -> {
            OfferSheetContent(
                host = host,
                offer = active.offer,
                queueSize = queueSize,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                reconnectingNotice = reconnectingNotice,
                onDisconnected = onDisconnected,
                modifier = modifier,
            )
        }

        is SystemDialogMoment.InventoryOrSocialOffer -> {
            OfferSheetContent(
                host = host,
                offer = active.offer,
                queueSize = queueSize,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                reconnectingNotice = reconnectingNotice,
                onDisconnected = onDisconnected,
                modifier = modifier,
            )
        }

        is SystemDialogMoment.ScriptPermission -> {
            ScriptPermissionSheetContent(
                host = host,
                prompt = active.prompt,
                queueSize = queueSize,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                reconnectingNotice = reconnectingNotice,
                onDisconnected = onDisconnected,
                modifier = modifier,
            )
        }

        is SystemDialogMoment.ExperiencePermission -> {
            ExperiencePermissionSheetContent(
                host = host,
                prompt = active.prompt,
                queueSize = queueSize,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                reconnectingNotice = reconnectingNotice,
                onDisconnected = onDisconnected,
                modifier = modifier,
            )
        }

        is SystemDialogMoment.SimulatorAlert -> {
            SimulatorAlertSheetContent(
                record = active.record,
                queueSize = queueSize,
                onDismiss = { session.dismissNotification(active.record.id) },
                onDismissAndIgnore = { displayLabel ->
                    val _ = host.ignoreSimulatorAlert(
                        record = active.record,
                        displayLabel = displayLabel,
                    )
                    session.dismissNotification(active.record.id)
                },
                modifier = modifier,
            )
        }

        is SystemDialogMoment.ScriptDialogPrompt -> {
            ScriptDialogSheetContent(
                host = host,
                dialog = active.dialog,
                queueSize = queueSize,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                reconnectingNotice = reconnectingNotice,
                onDisconnected = onDisconnected,
                modifier = modifier,
            )
        }
    }
}

internal fun resolveSystemDialogShellOverlayBottomDp(
    shellOverlayBottomDp: Dp,
    leadingPaneBottomDockOnly: Boolean,
    isConstrained: Boolean,
    postureKind: DevicePostureKind,
    isRelocatedAboveHinge: Boolean,
): Dp {
    if (shellOverlayBottomDp <= 0.dp) return 0.dp
    if (isConstrained && postureKind == DevicePostureKind.BOOK && leadingPaneBottomDockOnly) {
        return 0.dp
    }
    if (isConstrained && postureKind == DevicePostureKind.TABLETOP && isRelocatedAboveHinge) {
        return 0.dp
    }
    return shellOverlayBottomDp
}

internal data class SystemDialogSheetHeights(
    val outerMaxHeight: Dp,
    val maxSheetHeight: Dp,
    val constrainedMaxHeight: Dp,
)

internal fun resolveSystemDialogSheetHeights(
    windowHeightDp: Dp,
    topSafeInsetDp: Dp,
    remainingTopClearanceDp: Dp,
    unconsumedBottomInsetDp: Dp,
    effectiveShellOverlayBottomDp: Dp,
    dragHandleHeightDp: Dp,
    isConstrained: Boolean,
    postureKind: DevicePostureKind,
    paneHeightDp: Dp,
): SystemDialogSheetHeights {
    val safeTopInsetDp = topSafeInsetDp.coerceAtLeast(0.dp)
    val safeRemainingTopClearanceDp = remainingTopClearanceDp.coerceAtLeast(0.dp)
    val safeUnconsumedBottomInsetDp = unconsumedBottomInsetDp.coerceAtLeast(0.dp)
    val safeShellOverlayBottomDp = effectiveShellOverlayBottomDp.coerceAtLeast(0.dp)
    val safeDragHandleHeightDp = dragHandleHeightDp.coerceAtLeast(0.dp)

    val outerAvailableHeight = (windowHeightDp - safeTopInsetDp).coerceAtLeast(0.dp)
    val effectiveBottomClearanceDp = maxOf(safeUnconsumedBottomInsetDp, safeShellOverlayBottomDp)
    val availableViewportHeight = (windowHeightDp - safeTopInsetDp - effectiveBottomClearanceDp)
        .coerceAtLeast(0.dp)
    val availableBodyHeight = (availableViewportHeight - safeDragHandleHeightDp).coerceAtLeast(0.dp)
    val maxSheetHeight = if (windowHeightDp > 0.dp) {
        (availableViewportHeight * 0.65f)
            .coerceAtLeast(240.dp)
            .coerceAtMost(availableBodyHeight)
    } else {
        480.dp
    }
    val outerMaxHeight = when {
        isConstrained && paneHeightDp > 0.dp ->
            (paneHeightDp - safeRemainingTopClearanceDp).coerceAtLeast(0.dp)

        windowHeightDp > 0.dp -> outerAvailableHeight

        else -> Dp.Unspecified
    }
    val constrainedMaxHeight = if (
        isConstrained &&
        postureKind == DevicePostureKind.TABLETOP &&
        paneHeightDp > 0.dp
    ) {
        val tabletopBodyCap = (
            paneHeightDp -
                safeRemainingTopClearanceDp -
                effectiveBottomClearanceDp -
                safeDragHandleHeightDp
            ).coerceAtLeast(0.dp)
        maxSheetHeight.coerceAtMost(tabletopBodyCap)
    } else {
        maxSheetHeight
    }
    return SystemDialogSheetHeights(
        outerMaxHeight = outerMaxHeight,
        maxSheetHeight = maxSheetHeight,
        constrainedMaxHeight = constrainedMaxHeight,
    )
}

@Composable
internal fun SystemDialogSheetContainer(
    categoryLabel: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    queueSize: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    sheetTestTag: String = "system_dialog_sheet",
    accentColorOverride: androidx.compose.ui.graphics.Color? = null,
    transitionAudioKey: Any? = Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val shellOverlayBottomDp = LocalShellOverlayInsets.current.calculateBottomPadding()
    val leadingPaneBottomDockOnly = LocalShellLeadingPaneBottomDock.current
    val dragHandleHeightDp = 48.dp
    val accent = accentColorOverride ?: cs.primary
    val currentOnClose by rememberUpdatedState(onClose)
    val transitionAudio = rememberModalTransitionAudioController(
        lifecycleKey = transitionAudioKey,
    )
    val motion = rememberEffectiveLinkpointMotion()
    var isDragging by remember(transitionAudioKey) { mutableStateOf(false) }
    var dragOffsetPx by remember(transitionAudioKey) { mutableFloatStateOf(0f) }
    val targetDragOffsetPx = if (isDragging) dragOffsetPx else 0f
    val animatedDragOffsetPx = if (motion.isMotionCollapsed) {
        targetDragOffsetPx
    } else {
        val animated by animateFloatAsState(
            targetValue = targetDragOffsetPx,
            animationSpec = motion.settleSpec(),
            label = "system_dialog_drag_offset",
        )
        animated
    }
    val dismissDistancePx = with(density) { 72.dp.toPx() }
    val dismissVelocityPxPerSec = DockedViewportDetentMath.FLING_VELOCITY_THRESHOLD_PX_PER_SEC
    val dragState = rememberDraggableState { delta ->
        dragOffsetPx = (dragOffsetPx + delta).coerceAtLeast(0f)
    }
    val dragHandleCd = stringResource(R.string.system_dialog_close)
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
            // ui-audio-quiet: onInvoke emits modal close transition audio via transitionAudio
            sound = null,
            allowDuringTextInput = true,
            onInvoke = {
                transitionAudio.emitCloseOnce()
                currentOnClose()
            },
        ),
        priority = SoftKeyPriority.MODAL,
    )

    ProvideModalTransitionAudioScope(transitionAudio) {
        HingeSafeModalFrame(
            modifier = modifier,
            paneContentAlignment = Alignment.BottomCenter,
            fillWindowWhenUnconstrained = false,
            paneTestTag = "hinge_safe_system_dialog_pane",
        ) { safePane ->
            val safeChromeInsets = safeAreaChromeInsets()
            val topSafeInsetPx = safeChromeInsets.getTop(density)
            val topSafeInsetDp = with(density) { topSafeInsetPx.toDp() }
            val remainingTopClearanceDp = with(density) {
                (topSafeInsetPx - safePane.safePanePx.topPx).coerceAtLeast(0f).toDp()
            }
            val rawBottomInsetPx = safeChromeInsets.union(WindowInsets.ime).getBottom(density)
            val unconsumedBottomInsetDp = with(density) {
                (rawBottomInsetPx - safePane.consumedBottomInsetPx).coerceAtLeast(0).toDp()
            }
            val effectiveShellOverlayBottomDp = resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = shellOverlayBottomDp,
                leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
                isConstrained = safePane.isConstrained,
                postureKind = safePane.postureKind,
                isRelocatedAboveHinge = safePane.isRelocatedAboveHinge,
            )
            val sheetHeights = resolveSystemDialogSheetHeights(
                windowHeightDp = windowHeightDp,
                topSafeInsetDp = topSafeInsetDp,
                remainingTopClearanceDp = remainingTopClearanceDp,
                unconsumedBottomInsetDp = unconsumedBottomInsetDp,
                effectiveShellOverlayBottomDp = effectiveShellOverlayBottomDp,
                dragHandleHeightDp = dragHandleHeightDp,
                isConstrained = safePane.isConstrained,
                postureKind = safePane.postureKind,
                paneHeightDp = safePane.paneHeightDp,
            )
            val sheetMaxWidth = if (safePane.isConstrained && safePane.paneWidthDp > 0.dp) {
                560.dp.coerceAtMost(safePane.paneWidthDp)
            } else {
                560.dp
            }
            val outerMaxHeight = sheetHeights.outerMaxHeight
            val constrainedMaxHeight = sheetHeights.constrainedMaxHeight
            ThemedDockedSheetSurface(
                modifier = Modifier
                    .widthIn(max = sheetMaxWidth)
                    .fillMaxWidth()
                    .then(
                        if (outerMaxHeight != Dp.Unspecified) {
                            Modifier.heightIn(max = outerMaxHeight)
                        } else {
                            Modifier
                        },
                    )
                    .offset { IntOffset(0, animatedDragOffsetPx.roundToInt().coerceAtLeast(0)) }
                    .testTag("system_dialog_sheet_host"),
                accentColor = accent,
                paneTitleText = categoryLabel,
                showDragHandle = false,
                applyNavigationBarsPadding = true,
                applyImePadding = false,
                insetsModifier = Modifier
                    .safeBottomBarOrImePadding()
                    .padding(bottom = effectiveShellOverlayBottomDp),
                dragHandle = { handleStyle, defaultHandleColor ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = dragState,
                                onDragStarted = {
                                    isDragging = true
                                    dragOffsetPx = 0f
                                },
                                onDragStopped = { velocity ->
                                    val shouldDismiss = dragOffsetPx >= dismissDistancePx ||
                                        velocity >= dismissVelocityPxPerSec
                                    isDragging = false
                                    dragOffsetPx = 0f
                                    if (shouldDismiss) {
                                        transitionAudio.emitCloseOnce()
                                        currentOnClose()
                                    }
                                },
                            )
                            .semantics {
                                contentDescription = dragHandleCd
                            }
                            .testTag("system_dialog_drag_handle"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ThemedSheetDragHandle(
                            style = handleStyle,
                            color = if (isDragging) accent else defaultHandleColor,
                            secondaryColor = cs.secondary,
                        )
                    }
                },
            ) {
                val sheetCs = MaterialTheme.colorScheme
                val sheetAccent = accentColorOverride ?: sheetCs.primary
                ThemedToolPanel(
                    title = categoryLabel,
                    titleTestTag = "system_dialog_category_label",
                    accentColor = sheetAccent,
                    onClose = {
                        transitionAudio.emitCloseOnce()
                        currentOnClose()
                    },
                    closeTestTag = "system_dialog_close",
                    playCloseSound = false,
                    leadingHeaderContent = {
                        Box(modifier = Modifier.padding(end = look.densityTokens.listSpacing)) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = LocalContentColor.current,
                                modifier = Modifier
                                    .size(18.dp)
                                    .testTag("system_dialog_category_icon"),
                            )
                        }
                    },
                    headerActions = if (queueSize > 1) {
                        {
                            ThemedSurface(
                                shape = look.badgeShape,
                                containerColor = sheetCs.surfaceContainerHighest,
                                contentColor = sheetCs.onSurfaceVariant,
                                modifier = Modifier.testTag("system_dialog_queue_badge"),
                            ) {
                                Text(
                                    text = stringResource(R.string.system_dialog_queue_counter, queueSize),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(
                                        horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                        vertical = 2.dp,
                                    ),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    scrollableBody = true,
                    embeddedInSheet = true,
                    bodyPaddingOverride = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.sectionSpacing,
                        vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                    ),
                    bodySpacingOverride = look.densityTokens.listSpacing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = constrainedMaxHeight)
                        .testTag(sheetTestTag),
                ) {
                    content()
                }
            }
        }
    }
}

internal fun resolveSystemDialogMetadataBorderColor(
    outlineVariant: Color,
    surfaceContainerLow: Color,
    chromeFloor: Double,
): Color = ColorContrast.ensureMinContrast(
    fg = outlineVariant,
    bg = surfaceContainerLow,
    minRatio = chromeFloor,
)

@Composable
internal fun SystemDialogMetadataBox(
    text: String,
    modifier: Modifier = Modifier,
    testTag: String = "system_dialog_metadata_box",
) {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val shape = look.tileShape
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cs.surfaceContainerLow)
            .themedDashedBorder(
                shape = shape,
                containerColor = cs.surfaceContainerLow,
            )
            .padding(LocalLinkpointDensity.current.listSpacing)
            .testTag(testTag),
    ) {
        Text(
            text = trimmed,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

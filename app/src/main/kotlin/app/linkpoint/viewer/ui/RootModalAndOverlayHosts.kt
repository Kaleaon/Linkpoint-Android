package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun RootNotificationDrawerHost(
    host: ViewerHost,
    onOpenSettings: () -> Unit,
) {
    val showNotificationDrawer by host.notificationDrawerOpen.collectAsStateWithLifecycle()
    if (showNotificationDrawer) {
        NotificationCenterDrawer(
            host = host,
            onDismiss = host::closeNotificationDrawer,
            onOpenFullScreen = {
                host.notificationDrawerOpen.value = false
                host.requestAppNavigation(tab = "MORE", moreScreen = "NOTICES")
            },
            onOpenNotificationSettings = onOpenSettings,
        )
    }
}

internal fun shouldSuppressFloatingTeleportError(
    currentDestination: NavDestination,
    activeMoreSubscreen: String?,
): Boolean = currentDestination == NavDestination.MAP ||
    (
        currentDestination == NavDestination.MORE &&
            (activeMoreSubscreen == MoreScreen.PLACES.name || activeMoreSubscreen.equals("TELEPORT", ignoreCase = true))
        )

@Composable
internal fun BoxScope.RootModalAndStatusOverlays(
    host: ViewerHost,
    isZen: Boolean,
    currentDestination: NavDestination,
    snack: SnackbarHostState,
    onOpenSettings: (String?) -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val recentTeleportLocations by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val teleportState by session.teleportSession.collectAsStateWithLifecycle()
    val activeMoreSubscreen by host.activeMoreSubscreen.collectAsStateWithLifecycle()
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val canSkipAndRetryLater = remember(teleportState, hopItineraryState) {
        host.hopItineraryController.canSkipAndRetryLater(teleportState)
    }
    val suppressFloatingTeleportError = shouldSuppressFloatingTeleportError(
        currentDestination = currentDestination,
        activeMoreSubscreen = activeMoreSubscreen,
    )
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        paneContentAlignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxSize(),
        paneTestTag = "teleport_banner_overlay_pane",
    ) { overlayMetrics ->
        TeleportModalSheet(
            session = session,
            recentLocations = recentTeleportLocations,
            onSelectRecentLocation = { host.teleportToHistoryLocation(it) },
            onClearRecentHistory = { clearRecentTeleportHistoryWithUndo(host, context, snack) },
            onRaiseMaturityAndRetry = { host.raiseAccountMaturityAndRetryTeleport() },
            onOpenMaturitySettings = {
                session.cancelTeleportSession()
                onOpenSettings(SETTINGS_MATURITY_PANEL_KEY)
            },
            canSkipAndRetryLater = canSkipAndRetryLater,
            onSkipAndRetryLater = {
                val _ = host.hopItineraryController.skipAndRetryLaterCurrentStop()
            },
            suppressErrorBanner = suppressFloatingTeleportError,
            maxHeightDp = if (
                overlayMetrics.isConstrained &&
                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
            ) {
                overlayMetrics.paneHeightDp
            } else {
                Dp.Unspecified
            },
        )
    }
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        paneContentAlignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxSize(),
        paneTestTag = "autopilot_chip_overlay_pane",
    ) {
        RootAutoPilotChipOverlay(
            isZen = isZen,
            destination = currentDestination,
            host = host,
        )
    }
    val posture = LocalWindowPosture.current
    SystemDialogSheetHost(
        host = host,
        modifier = if (posture.isBook || posture.isTabletop) {
            Modifier.fillMaxSize()
        } else {
            Modifier.align(Alignment.BottomCenter)
        },
        isZen = isZen,
        renderPaymentModal = { target ->
            LindenPaymentModal(
                host = host,
                target = target,
                onDismiss = host::dismissPaymentModal,
            )
        },
    )
    val mediaFilterSnapshot by host.mediaDomainFilter.collectAsStateWithLifecycle()
    mediaFilterSnapshot.activePrompt?.let { prompt ->
        MediaFilterConsentDialog(
            prompt = prompt,
            onDecision = { decision ->
                host.respondToMediaFilterPrompt(prompt.domain, decision)
            },
        )
    }
    ReaderModelDownloadConfirmationHost(controller = host.chatTranslationController)
}

@Composable
internal fun RootAutoPilotChipOverlay(
    isZen: Boolean,
    destination: NavDestination,
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    if (!shouldShowRootAutoPilotChip(isZen = isZen, destination = destination)) return
    val session = host.session
    val autoPilot by session.autoPilot.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AutoPilotFloatingChip(
        autoPilot = autoPilot,
        onStop = { session.stopAutoPilot(context.getString(R.string.world_chat_status_autopilot_stopped)) },
        modifier = modifier,
    )
}

@Composable
internal fun RootModalDialogs(
    host: ViewerHost,
    abuseReportTarget: ViewerHost.AbuseReportTarget?,
    inventoryShareTarget: ViewerHost.InventoryShareTarget?,
) {
    abuseReportTarget?.let { target ->
        ReportAbuseDialog(
            host = host,
            target = target,
            onDismiss = host::dismissAbuseReport,
        )
    }
    val evidenceLockerOpen by host.evidenceLockerOpen.collectAsStateWithLifecycle()
    if (evidenceLockerOpen) {
        IncidentEvidenceLockerSheet(
            host = host,
            onDismiss = host::dismissEvidenceLocker,
        )
    }
    inventoryShareTarget?.let { target ->
        InventorySharePickerSheet(
            host = host,
            target = target,
            onDismiss = host::dismissInventorySharePicker,
        )
    }
    ExternalTeleportConfirmDialog(host)
    PreTeleportReadinessSheet(host)
    ExternalLocalRegionPairingDialog(host)
    CrossGridReminderTeleportConfirmDialog(host)
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    hopItineraryState.pendingCrossGridStop?.let { crossGridPrompt ->
        CrossGridHopStopConfirmDialog(
            prompt = crossGridPrompt,
            onConfirm = host.hopItineraryController::confirmCrossGridStopTeleport,
            onDismiss = host.hopItineraryController::dismissCrossGridStopTeleport,
        )
    }
    UriChatCommandConfirmDialog(host)
    UriRoutineTriggerConfirmDialog(host)
    UriGroupInspectorDialog(host)
    UriParcelInspectorDialog(host)
    UriAgentActionConfirmSheetHost(host)
    UriObjectImInfoSheetHost(host)
    UriExperienceInspectorSheetHost(host)
    UriClassifiedInspectorSheetHost(host)
    UriEventInspectorSheetHost(host)
    UriSpatialPinImportSheetHost(host)
    ShoppingWishlistDrawerHost(host)
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    val pendingMove = (unpackProgress as? UnpackProgressState.Working)?.moveConfirmation
    if (pendingMove != null) {
        ThemedDialog(
            title = stringResource(R.string.unpack_move_confirm_title),
            onDismissRequest = { pendingMove.respond(false) },
            modifier = Modifier.testTag("bulk_unpack_move_confirmation"),
            dismissButton = {
                ThemedButton(
                    onClick = { pendingMove.respond(false) },
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(stringResource(UiComponentsR.string.action_cancel)) }
            },
            confirmButton = {
                ThemedButton(
                    onClick = { pendingMove.respond(true) },
                    variant = ThemedButtonVariant.PRIMARY,
                ) { Text(stringResource(R.string.unpack_move_confirm_cta)) }
            },
        ) {
            Text(stringResource(R.string.unpack_move_confirm_body, pendingMove.itemCount))
        }
    }
}

@Composable
internal fun RootZenExitChromePreview(
    formattedTitle: String,
    destination: NavDestination,
    alpha: Float,
    navLayout: NavigationLayoutProjection = NavigationLayoutProjection.DEFAULT,
) {
    val look = LocalLinkpointLook.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha }
            .testTag("zen_exit_chrome_preview"),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        ThemedViewportOverlay(
            shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.hudOverlaySurface(look),
            allowTacticalFrame = false,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeTopBarPadding()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formattedTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ThemedViewportOverlay(
            shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.hudOverlaySurface(look),
            allowTacticalFrame = false,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeBottomBarPadding()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val compactSelection = navLayout.compactSelectionFor(destination)
                navLayout.compactItems.forEach { dest ->
                    Text(
                        text = stringResource(dest.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (dest == compactSelection) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun UriChatCommandConfirmDialog(host: ViewerHost) {
    val pending by host.pendingChatCommandPrompt.collectAsStateWithLifecycle()
    val cmd = pending ?: return
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(R.string.uri_chat_confirm_title),
        subtitle = stringResource(R.string.uri_chat_confirm_subtitle, cmd.channel),
        accentColor = cs.primary,
        onDismissRequest = host::dismissPendingChatCommand,
        modifier = Modifier.testTag("uri_chat_command_confirm_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissPendingChatCommand,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_chat_command_cancel"),
            ) {
                Text(stringResource(FeatureSocialR.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmPendingChatCommand,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_chat_command_confirm"),
            ) {
                Text(stringResource(R.string.uri_chat_confirm_send))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = stringResource(R.string.uri_chat_confirm_body, cmd.channel),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
        )
        ThemedSurface(
            shape = LocalLinkpointLook.current.cardShape,
            containerColor = contentCs.surfaceContainerLowest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = cmd.message,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                    ),
                    vertical = LocalLinkpointDensity.current.cardPadding,
                ),
            )
        }
    }
}

@Composable
internal fun UriRoutineTriggerConfirmDialog(host: ViewerHost) {
    val pending by host.pendingRoutineTrigger.collectAsStateWithLifecycle()
    val trigger = pending ?: return
    UriRoutineTriggerConfirmDialogContent(
        trigger = trigger,
        onDismiss = host::dismissPendingRoutineTrigger,
        onConfirm = host::confirmPendingRoutineTrigger,
    )
}

@Composable
internal fun ExternalLocalRegionPairingDialog(host: ViewerHost) {
    val pending by host.pendingLocalRegionPairing.collectAsStateWithLifecycle()
    val payload = pending ?: return
    val scope = rememberCoroutineScope()
    val defaultLocalRegionName = stringResource(R.string.shell_local_region_default_name)
    app.linkpoint.viewer.ui.qr.ScannedLocalRegionConfirmDialog(
        payload = payload,
        onConfirm = {
            host.dismissLocalRegionPairing()
            scope.launch {
                try {
                    val _ = host.addCustomGrid(
                        rawUri = payload.loginUrl,
                        customLabel = payload.label ?: defaultLocalRegionName,
                        tlsFingerprintSha256 = payload.tlsFingerprintSha256,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort custom grid save; user can still add manually from LoginScreen.
                }
            }
        },
        onDismiss = host::dismissLocalRegionPairing,
    )
}

@Composable
internal fun CrossGridReminderTeleportConfirmDialog(host: ViewerHost) {
    val prompt by host.pendingCrossGridReminderTeleport.collectAsStateWithLifecycle()
    val pending = prompt ?: return
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(R.string.event_reminder_cross_grid_title),
        accentColor = cs.error,
        onDismissRequest = host::dismissCrossGridReminderTeleport,
        modifier = Modifier.testTag("cross_grid_reminder_teleport_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissCrossGridReminderTeleport,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("cross_grid_reminder_teleport_cancel"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(FeatureSocialR.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmCrossGridReminderTeleport,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("cross_grid_reminder_teleport_confirm"),
            ) {
                Text(stringResource(R.string.event_reminder_cross_grid_confirm))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = stringResource(
                R.string.event_reminder_cross_grid_body,
                pending.reminderGridScope,
                activeGrid.label,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = contentCs.onSurface,
        )
    }
}

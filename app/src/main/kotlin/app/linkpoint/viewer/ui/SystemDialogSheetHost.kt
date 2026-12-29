package app.linkpoint.viewer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ScriptDialogMacroEngine
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ExperiencePermissionDecision
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionRestartAlertParser
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogHistoryEntry
import app.linkpoint.core.model.ScriptDialogHistoryOutcome
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogRecordingState
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScriptDialogMacro
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ProvideModalTransitionAudioScope
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSheetDragHandle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberModalTransitionAudioController
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Pure detector identifying region restart / simulator shutdown estate alerts from
 * [NotificationKind.SIMULATOR_ALERT] records so evacuation actions (`TELEPORT HOME`, `STAY`,
 * `DISMISS`) can be surfaced immediately.
 */
object RegionRestartAlertDetector {
    fun isRegionRestartAlert(record: NotificationRecord): Boolean {
        if (record.kind != NotificationKind.SIMULATOR_ALERT) return false
        return isRegionRestartMessage(record.title, record.body)
    }

    fun isRegionRestartMessage(title: String, body: String): Boolean = RegionRestartAlertParser.isRestartMessage(title, body)
}

/**
 * Unified representation of all six Second Life system moments managed by [SystemDialogSheetHost],
 * ordered by deterministic [priority] (lower value = higher urgency).
 */
sealed class SystemDialogMoment(val priority: Int) {
    /** Priority 0: High-risk `PERMISSION_DEBIT` / elevated script permission (bypasses DND). */
    data class CautionScriptPermission(val prompt: ScriptPermissionPrompt) : SystemDialogMoment(0)

    /** Priority 1: Region restart / estate evacuation alert (bypasses DND). */
    data class RegionRestartAlert(val record: NotificationRecord) : SystemDialogMoment(1)

    /** Priority 2: Incoming teleport lure or teleport request. */
    data class TeleportOffer(val offer: PendingOffer) : SystemDialogMoment(2)

    /** Priority 3: Confirmed L$ payment prompt (`PayPriceReply` + two-step `MoneyTransferRequest`). */
    data class PaymentPrompt(val target: PaymentTarget) : SystemDialogMoment(3)

    /** Priority 4: Inventory offer, friendship offer, or group invitation. */
    data class InventoryOrSocialOffer(val offer: PendingOffer) : SystemDialogMoment(4)

    /** Priority 5: Standard script runtime permission (`llRequestPermissions`). */
    data class ScriptPermission(val prompt: ScriptPermissionPrompt) : SystemDialogMoment(5)

    /** Priority 5: Second Life Experience permission request (UDP `ScriptQuestion` with `ExperienceID`). */
    data class ExperiencePermission(val prompt: ExperiencePermissionPrompt) : SystemDialogMoment(5)

    /** Priority 6: General simulator / estate alert (`NotificationKind.SIMULATOR_ALERT`). */
    data class SimulatorAlert(val record: NotificationRecord) : SystemDialogMoment(6)

    /** Priority 7: Scripted object dialog (`llDialog` / `llTextBox`). */
    data class ScriptDialogPrompt(val dialog: ScriptDialog) : SystemDialogMoment(7)
}

/**
 * Pure deterministic queue builder for [SystemDialogSheetHost].
 * Prioritizes:
 * 1. Caution script permissions (`requiresCaution`) — always surfaced even under DND/zen.
 * 2. Region restart alerts (`NotificationKind.SIMULATOR_ALERT` matching restart detector) — always surfaced.
 * 3. Teleport lures & teleport requests.
 * 4. L$ payment prompts.
 * 5. Inventory & social offers.
 * 6. Standard script permissions.
 * 7. General simulator alerts.
 * 8. `llDialog` / `llTextBox` prompts.
 */
object SystemDialogQueueBuilder {
    fun buildQueue(
        scriptPermissions: List<ScriptPermissionPrompt>,
        notifications: List<NotificationRecord>,
        offers: List<PendingOffer>,
        paymentTarget: PaymentTarget?,
        dialogs: List<ScriptDialog>,
        doNotDisturb: Boolean,
        isZen: Boolean = false,
        experiencePermissions: List<ExperiencePermissionPrompt> = emptyList(),
    ): List<SystemDialogMoment> {
        val moments = mutableListOf<SystemDialogMoment>()

        // 0. Caution script permissions always bypass DND and Zen mode for account safety.
        scriptPermissions.filter { it.requiresCaution }.forEach {
            moments += SystemDialogMoment.CautionScriptPermission(it)
        }

        // 1. Region restart alerts always bypass DND so residents can evacuate before shutdown.
        val unreadAlerts = notifications.filter {
            it.kind == NotificationKind.SIMULATOR_ALERT && it.status == NotificationStatus.UNREAD
        }
        val (restartAlerts, generalAlerts) = unreadAlerts.partition {
            RegionRestartAlertDetector.isRegionRestartAlert(it)
        }
        restartAlerts.forEach { moments += SystemDialogMoment.RegionRestartAlert(it) }

        // 3. User-initiated payment target always surfaces regardless of DND.
        if (paymentTarget != null) {
            moments += SystemDialogMoment.PaymentPrompt(paymentTarget)
        }

        if (!doNotDisturb && !isZen) {
            // 2. Teleport lures & teleport requests
            val (teleportOffers, otherOffers) = offers.partition {
                it is PendingOffer.Lure || it is PendingOffer.TeleportRequest
            }
            teleportOffers.forEach { moments += SystemDialogMoment.TeleportOffer(it) }

            // 4. Inventory offers, group invitations, friend requests
            otherOffers.forEach { moments += SystemDialogMoment.InventoryOrSocialOffer(it) }

            // 5. Standard (non-caution) script permissions & Experience permission prompts
            scriptPermissions.filterNot { it.requiresCaution }.forEach {
                moments += SystemDialogMoment.ScriptPermission(it)
            }
            experiencePermissions.forEach {
                moments += SystemDialogMoment.ExperiencePermission(it)
            }

            // 6. General simulator alerts
            generalAlerts.forEach { moments += SystemDialogMoment.SimulatorAlert(it) }

            // 7. Script dialogs (llDialog / llTextBox)
            dialogs.forEach { moments += SystemDialogMoment.ScriptDialogPrompt(it) }
        } else {
            // Worn HUD dialogs bypass DND and Zen mode so residents can still operate AO/outfit/pose HUDs.
            dialogs.filter { it.isFromWornHud }.forEach {
                moments += SystemDialogMoment.ScriptDialogPrompt(it)
            }
        }

        return moments.sortedBy { it.priority }
    }
}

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
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.chipShape,
        containerColor = bannerColors.container,
        contentColor = bannerColors.content,
        border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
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
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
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

    val queue = remember(
        scriptPermissions,
        experiencePermissions,
        notifications,
        offers,
        paymentTarget,
        dialogs,
        doNotDisturb,
        isZen,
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
        )
    }

    val active = queue.firstOrNull()
    if (active == null) {
        if (scriptDialogMacroReplay is ScriptDialogMacroReplayState.Running) {
            val horizontalPad = LocalLinkpointDensity.current.screenPadding
            val verticalPad = LocalLinkpointDensity.current.menuItemVerticalPadding
            HingeSafeOverlayFrame(
                modifier = modifier,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                paneContentAlignment = Alignment.BottomCenter,
                paneTestTag = "system_dialog_macro_replay_hinge_pane",
            ) { overlayMetrics ->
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

@Composable
private fun SystemDialogSheetContainer(
    categoryLabel: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    queueSize: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    sheetTestTag: String = "system_dialog_sheet",
    isUrgent: Boolean = false,
    accentColorOverride: androidx.compose.ui.graphics.Color? = null,
    transitionAudioKey: Any? = Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val safeChromeInsets = safeAreaChromeInsets()
    val topSafeInsetDp = with(density) { safeChromeInsets.getTop(density).toDp() }
    val bottomSafeInsetDp = with(density) {
        safeChromeInsets.union(WindowInsets.ime).getBottom(density).toDp()
    }
    val dragHandleHeightDp = 48.dp
    val outerAvailableHeight = (windowHeightDp - topSafeInsetDp).coerceAtLeast(0.dp)
    val availableViewportHeight = (windowHeightDp - topSafeInsetDp - bottomSafeInsetDp).coerceAtLeast(0.dp)
    val availableBodyHeight = (availableViewportHeight - dragHandleHeightDp).coerceAtLeast(0.dp)
    val maxSheetHeight = if (windowHeightDp > 0.dp) {
        (availableViewportHeight * 0.65f)
            .coerceAtLeast(240.dp)
            .coerceAtMost(availableBodyHeight)
    } else {
        480.dp
    }
    val accent = accentColorOverride ?: if (isUrgent) cs.primary else cs.secondary
    val currentOnClose by rememberUpdatedState(onClose)
    val transitionAudio = rememberModalTransitionAudioController(
        lifecycleKey = transitionAudioKey,
    )
    var isDragging by remember(transitionAudioKey) { mutableStateOf(false) }
    var dragOffsetPx by remember(transitionAudioKey) { mutableFloatStateOf(0f) }
    val animatedDragOffsetPx by animateFloatAsState(
        targetValue = if (isDragging) dragOffsetPx else 0f,
        label = "system_dialog_drag_offset",
    )
    val dismissDistancePx = with(density) { 72.dp.toPx() }
    val dismissVelocityPxPerSec = DockedViewportDetentMath.FLING_VELOCITY_THRESHOLD_PX_PER_SEC
    val dragState = rememberDraggableState { delta ->
        dragOffsetPx = (dragOffsetPx + delta).coerceAtLeast(0f)
    }
    val dragHandleCd = stringResource(R.string.system_dialog_close)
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
            sound = null,
            onInvoke = {
                transitionAudio.emitCloseOnce()
                currentOnClose()
            },
        ),
    )

    ProvideModalTransitionAudioScope(transitionAudio) {
        HingeSafeModalFrame(
            modifier = modifier,
            paneContentAlignment = Alignment.BottomCenter,
            fillWindowWhenUnconstrained = false,
            paneTestTag = "hinge_safe_system_dialog_pane",
        ) { safePane ->
            val sheetMaxWidth = if (safePane.isConstrained && safePane.paneWidthDp > 0.dp) {
                560.dp.coerceAtMost(safePane.paneWidthDp)
            } else {
                560.dp
            }
            val outerMaxHeight = when {
                safePane.isConstrained && safePane.paneHeightDp > 0.dp -> safePane.paneHeightDp
                windowHeightDp > 0.dp -> outerAvailableHeight
                else -> Dp.Unspecified
            }
            val constrainedMaxHeight = if (
                safePane.isConstrained &&
                safePane.postureKind == DevicePostureKind.TABLETOP &&
                safePane.paneHeightDp > 0.dp
            ) {
                val effectiveBottomInsetDp = if (safePane.isRelocatedAboveHinge) 0.dp else bottomSafeInsetDp
                val tabletopBodyCap = (safePane.paneHeightDp - effectiveBottomInsetDp - dragHandleHeightDp)
                    .coerceAtLeast(0.dp)
                maxSheetHeight.coerceAtMost(tabletopBodyCap)
            } else {
                maxSheetHeight
            }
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
                applyImePadding = true,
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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = constrainedMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding)
                        .testTag(sheetTestTag),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = categoryLabel.uppercase(Locale.getDefault()),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .linkpointHeading(),
                            )
                            if (queueSize > 1) {
                                ThemedSurface(
                                    shape = look.badgeShape,
                                    containerColor = cs.surfaceContainerHighest,
                                    contentColor = cs.onSurfaceVariant,
                                    modifier = Modifier.testTag("system_dialog_queue_badge"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.system_dialog_queue_counter, queueSize),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        ThemedButton(
                            onClick = {
                                transitionAudio.emitCloseOnce()
                                onClose()
                            },
                            variant = ThemedButtonVariant.TEXT,
                            playInteractionSound = false,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("system_dialog_close"),
                        ) {
                            Text(
                                text = stringResource(R.string.system_dialog_close),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    content()
                }
            }
        }
    }
}

@Composable
private fun RegionRestartSheetContent(
    record: NotificationRecord,
    restartState: RegionRestartState?,
    landmarks: List<RegionRestartLandmarkOption>,
    isConnected: Boolean,
    reconnectingNotice: String?,
    queueSize: Int,
    onTeleportToLandmark: (RegionRestartLandmarkOption) -> Unit,
    onTeleportHome: () -> Unit,
    onStay: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: () -> Unit = onDismiss,
) {
    RegionRestartEvacuationSheet(
        record = record,
        restartState = restartState,
        landmarks = landmarks,
        isConnected = isConnected,
        reconnectingNotice = reconnectingNotice,
        queueSize = queueSize,
        onTeleportToLandmark = onTeleportToLandmark,
        onTeleportHome = onTeleportHome,
        onStay = onStay,
        onDismiss = onDismiss,
        onClose = onClose,
        modifier = modifier,
    )
}

@Composable
internal fun RegionRestartEvacuationSheet(
    record: NotificationRecord,
    restartState: RegionRestartState?,
    landmarks: List<RegionRestartLandmarkOption>,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    reconnectingNotice: String? = null,
    queueSize: Int = 1,
    onTeleportToLandmark: (RegionRestartLandmarkOption) -> Unit,
    onTeleportHome: () -> Unit,
    onStay: () -> Unit,
    onDismiss: () -> Unit,
    onClose: () -> Unit = onDismiss,
    nowMsProvider: () -> Long = System::currentTimeMillis,
) {
    val cs = MaterialTheme.colorScheme
    val regionName = restartState?.regionName?.takeIf { it.isNotBlank() }
    val headline = if (regionName != null) {
        stringResource(R.string.region_restart_title_region, regionName)
    } else {
        record.title.ifBlank { stringResource(R.string.system_dialog_region_restart_fallback) }
    }
    val bodyText = restartState?.rawMessage?.takeIf { it.isNotBlank() } ?: record.body
    val announcementText = stringResource(R.string.system_dialog_estate_message_announcement, headline, bodyText)
    val remainingSeconds = rememberRestartRemainingSeconds(
        restartAtMs = restartState?.restartAtMs,
        nowMsProvider = nowMsProvider,
    )
    var selectedLandmarkId by remember(record.id) { mutableStateOf<UUID?>(null) }
    val selectedLandmark = remember(landmarks, selectedLandmarkId) {
        landmarks.firstOrNull { it.assetId == selectedLandmarkId } ?: landmarks.firstOrNull()
    }

    SystemDialogSheetContainer(
        categoryLabel = stringResource(R.string.system_dialog_category_estate_message),
        icon = LinkpointIcons.Status.Warning,
        queueSize = queueSize,
        onClose = onClose,
        modifier = modifier,
        sheetTestTag = "region_restart_sheet",
        isUrgent = true,
        accentColorOverride = cs.secondary,
        transitionAudioKey = "region_restart:${record.id}",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = headline,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .linkpointHeading()
                    .testTag("region_restart_headline"),
            )
            if (remainingSeconds != null) {
                RegionRestartCountdownBadge(
                    remainingSeconds = remainingSeconds,
                    testTagName = "region_restart_countdown",
                )
            }
        }

        Text(
            text = bodyText,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = announcementText,
            ),
        )

        if (!reconnectingNotice.isNullOrBlank()) {
            ThemedInlineStatusText(
                text = reconnectingNotice,
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("region_restart_reconnecting_notice"),
            )
        }

        if (landmarks.isNotEmpty() && selectedLandmark != null) {
            RegionRestartLandmarkPicker(
                landmarks = landmarks,
                selectedLandmark = selectedLandmark,
                onSelectLandmark = { selectedLandmarkId = it.assetId },
                selectorTestTag = "region_restart_landmark_selector",
                optionTagPrefix = "region_restart_landmark_option",
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (selectedLandmark != null) {
                ThemedButton(
                    onClick = { onTeleportToLandmark(selectedLandmark) },
                    enabled = isConnected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("region_restart_teleport_landmark"),
                ) {
                    Text(
                        text = stringResource(R.string.region_restart_teleport_landmark),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                AdaptiveCompactActionRow(
                    primaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onTeleportHome,
                            enabled = isConnected,
                            variant = ThemedButtonVariant.OUTLINED,
                            border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
                            modifier = actionModifier.testTag("region_restart_teleport_home"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_teleport_home),
                                color = cs.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    secondaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onStay,
                            variant = ThemedButtonVariant.OUTLINED,
                            border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                            modifier = actionModifier.testTag("region_restart_stay"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_stay),
                                color = cs.onSurfaceVariant,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    },
                )
            } else {
                ThemedButton(
                    onClick = onTeleportHome,
                    enabled = isConnected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("region_restart_teleport_home"),
                ) {
                    Text(
                        text = stringResource(R.string.region_restart_teleport_home),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                AdaptiveCompactActionRow(
                    primaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onStay,
                            variant = ThemedButtonVariant.OUTLINED,
                            border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
                            modifier = actionModifier.testTag("region_restart_stay"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_stay),
                                color = cs.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    },
                    secondaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onDismiss,
                            variant = ThemedButtonVariant.OUTLINED,
                            border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                            modifier = actionModifier.testTag("region_restart_dismiss"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_dismiss),
                                color = cs.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SimulatorAlertSheetContent(
    record: NotificationRecord,
    queueSize: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    SystemDialogSheetContainer(
        categoryLabel = if (record.senderIsObject) {
            stringResource(R.string.system_dialog_category_object_alert)
        } else {
            stringResource(R.string.system_dialog_category_simulator_alert)
        },
        icon = LinkpointIcons.Comms.Notifications,
        queueSize = queueSize,
        onClose = onDismiss,
        modifier = modifier,
        sheetTestTag = "simulator_alert_sheet",
        isUrgent = record.modal,
        transitionAudioKey = "simulator_alert:${record.id}",
    ) {
        if (record.subtitle.isNotBlank()) {
            Text(
                text = record.subtitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.linkpointHeading(),
            )
        }
        Text(
            text = record.body,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("simulator_alert_dismiss"),
            ) {
                Text(stringResource(R.string.shell_notification_center_dismiss))
            }
        }
    }
}

internal fun isTeleportRequestBlockedByRlva(
    rlvaEnabled: Boolean,
    rlva: RlvaEngine,
    offer: PendingOffer,
): Boolean = rlvaEnabled &&
    offer is PendingOffer.TeleportRequest &&
    !MuteListCodec.isLinden(offer.fromName) &&
    !rlva.canAcceptTeleportRequest(offer.fromId)

@Composable
private fun OfferSheetContent(
    host: ViewerHost,
    offer: PendingOffer,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val lureBlockedByRlva = remember(rlvaEnabled, rlvaRestrictions, offer) {
        rlvaEnabled && offer is PendingOffer.Lure &&
            !host.session.rlva.canAcceptTeleportLure(offer.fromAgentId)
    }
    val teleportRequestBlockedByRlva = remember(rlvaEnabled, rlvaRestrictions, offer) {
        isTeleportRequestBlockedByRlva(
            rlvaEnabled = rlvaEnabled,
            rlva = host.session.rlva,
            offer = offer,
        )
    }
    val blockableSenderId = if (offer is PendingOffer.GroupInvitation) {
        null
    } else {
        offer.fromAgentId?.takeIf { it != UUID(0, 0) && it != host.session.selfId }
    }

    val (categoryLabel, icon) = when (offer) {
        is PendingOffer.Lure -> stringResource(R.string.system_dialog_category_teleport_lure) to LinkpointIcons.World.LocationPlace

        is PendingOffer.TeleportRequest -> stringResource(R.string.system_dialog_category_teleport_request) to LinkpointIcons.World.LocationPlace

        is PendingOffer.Friend -> stringResource(R.string.system_dialog_category_friendship_offer) to LinkpointIcons.Avatar.NearbyGroup

        is PendingOffer.InventoryOffer ->
            (
                if (offer.isTaskOffer) {
                    stringResource(R.string.system_dialog_category_object_inventory_offer)
                } else {
                    stringResource(R.string.system_dialog_category_inventory_offer)
                }
                ) to LinkpointIcons.Inventory.Object

        is PendingOffer.GroupInvitation -> stringResource(R.string.system_dialog_category_group_invitation) to LinkpointIcons.Avatar.NearbyGroup

        is PendingOffer.ConferenceInvitation -> stringResource(R.string.system_dialog_category_conference_invitation) to LinkpointIcons.Avatar.NearbyGroup
    }

    val displaySender = resolveOfferDisplaySender(
        offer = offer,
        hideNames = hideNames,
        anonymousResidentLabel = stringResource(R.string.system_dialog_anonymous_resident),
    )

    SystemDialogSheetContainer(
        categoryLabel = categoryLabel,
        icon = icon,
        queueSize = queueSize,
        onClose = {
            val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                host.session.declineOffer(offer)
            }
        },
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        sheetTestTag = "pending_offers_banner",
        isUrgent = offer is PendingOffer.Lure || offer is PendingOffer.TeleportRequest,
        transitionAudioKey = "offer:${offer.id}",
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "offer_reconnecting_banner")
        } else if (!reconnectingNotice.isNullOrBlank()) {
            ThemedInlineStatusText(
                text = reconnectingNotice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("offer_reconnecting_notice"),
            )
        }
        when (offer) {
            is PendingOffer.InventoryOffer -> {
                val assetTypeLabel =
                    stringResource(NotecardReaderLogic.typeLabelResForAssetType(offer.assetType))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = offer.text.ifBlank { assetTypeLabel },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointHeading(),
                    )
                    ThemedSurface(
                        shape = MaterialTheme.shapes.extraSmall,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = assetTypeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = if (offer.isTaskOffer) {
                        stringResource(R.string.system_dialog_offer_from_task, displaySender)
                    } else {
                        stringResource(R.string.system_dialog_offer_from, displaySender)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            is PendingOffer.GroupInvitation -> {
                Text(
                    text = offer.groupName.ifBlank { "—" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.linkpointHeading(),
                )
                Text(
                    text = stringResource(R.string.system_dialog_group_invited_by, displaySender),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val paid = offer.membershipFee > 0
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    containerColor = if (paid) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = if (paid) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.testTag("group_invite_fee_badge"),
                ) {
                    Text(
                        text = if (paid) {
                            stringResource(
                                R.string.system_dialog_group_enrollment_fee_paid,
                                LocaleFormatters.formatLinden(offer.membershipFee),
                            )
                        } else {
                            stringResource(
                                R.string.system_dialog_group_enrollment_fee_free,
                                LocaleFormatters.formatLinden(0),
                            )
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
                    )
                }
                if (offer.text.isNotBlank()) {
                    Text(
                        text = offer.text,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            is PendingOffer.ConferenceInvitation -> {
                Text(
                    text = offer.sessionName.ifBlank { stringResource(R.string.system_dialog_conference_fallback) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.system_dialog_group_invited_by, displaySender),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (offer.text.isNotBlank()) {
                    Text(
                        text = offer.text,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            is PendingOffer.Lure, is PendingOffer.Friend, is PendingOffer.TeleportRequest -> {
                val what = when (offer) {
                    is PendingOffer.Lure -> stringResource(R.string.system_dialog_offer_action_lure)
                    is PendingOffer.TeleportRequest -> stringResource(R.string.system_dialog_offer_action_tp_request)
                    else -> stringResource(R.string.system_dialog_offer_action_friend)
                }
                Text(
                    text = stringResource(R.string.system_dialog_offer_sender_action, displaySender, what),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.linkpointHeading(),
                )
                if (offer.text.isNotBlank()) {
                    Text(
                        text = offer.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (lureBlockedByRlva) {
                    Text(
                        text = stringResource(R.string.system_dialog_lure_rlva_blocked),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (teleportRequestBlockedByRlva) {
                    Text(
                        text = stringResource(R.string.system_dialog_tp_request_rlva_blocked),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        val acceptLabel = when (offer) {
            is PendingOffer.GroupInvitation ->
                if (offer.membershipFee > 0) {
                    stringResource(
                        R.string.system_dialog_offer_pay_and_join,
                        LocaleFormatters.formatLinden(offer.membershipFee),
                    )
                } else {
                    stringResource(R.string.system_dialog_offer_join_group)
                }

            is PendingOffer.ConferenceInvitation -> stringResource(R.string.system_dialog_offer_join)

            is PendingOffer.TeleportRequest -> stringResource(R.string.system_dialog_offer_send_teleport)

            is PendingOffer.Lure -> stringResource(R.string.system_dialog_offer_teleport)

            else -> stringResource(R.string.system_dialog_offer_accept)
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = {
                    if (runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.acceptOffer(offer)
                        } && offer is PendingOffer.ConferenceInvitation
                    ) {
                        host.conferenceTarget.value = offer.sessionId to offer.sessionName
                    }
                },
                enabled = isConnected && !lureBlockedByRlva && !teleportRequestBlockedByRlva,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offer_accept_button"),
            ) {
                Text(acceptLabel)
            }
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.declineOffer(offer)
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offer_decline_button"),
            ) {
                Text(stringResource(R.string.system_dialog_offer_decline))
            }
            if (blockableSenderId != null) {
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.declineOffer(offer)
                            host.session.muteEntity(
                                blockableSenderId,
                                offer.fromName,
                                isObject = (offer as? PendingOffer.InventoryOffer)?.isTaskOffer == true,
                            )
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offer_block_button"),
                ) {
                    Text(stringResource(R.string.system_dialog_offer_block), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
internal fun ScriptPermissionSheetContent(
    host: ViewerHost,
    prompt: ScriptPermissionPrompt,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val objectLabel = prompt.objectName.ifBlank { stringResource(R.string.system_dialog_scripted_object_fallback) }
    val ownerLabel = prompt.objectOwner.ifBlank { stringResource(R.string.system_dialog_unknown_fallback) }
    val permsLabel = prompt.permissionLabels.joinToString(", ")
    val permissionAnnouncement = stringResource(
        R.string.system_dialog_script_permission_announcement,
        objectLabel,
        ownerLabel,
        permsLabel,
    )

    SystemDialogSheetContainer(
        categoryLabel = stringResource(R.string.system_dialog_category_script_permission),
        icon = LinkpointIcons.System.Security,
        queueSize = queueSize,
        onClose = { host.session.ignoreScriptPermission(prompt) },
        modifier = modifier,
        sheetTestTag = "script_permission_banner",
        transitionAudioKey = "script_permission:${prompt.taskId}:${prompt.itemId}:${prompt.questions}",
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "script_permission_reconnecting_banner")
        } else if (!reconnectingNotice.isNullOrBlank()) {
            ThemedInlineStatusText(
                text = reconnectingNotice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("script_permission_reconnecting_notice"),
            )
        }
        Text(
            text = objectLabel,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.linkpointHeading(),
        )
        Text(
            text = stringResource(R.string.system_dialog_script_owner, ownerLabel),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.social_social_and_rlva_requests, permsLabel),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = permissionAnnouncement,
            ),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val blockObjectCd = stringResource(R.string.social_script_perm_block_object_cd, objectLabel, ownerLabel)
            val ignorePermCd = stringResource(R.string.social_script_perm_ignore_cd, permsLabel, objectLabel, ownerLabel)
            val denyPermCd = stringResource(R.string.social_script_perm_deny_cd, permsLabel, objectLabel, ownerLabel)
            val grantPermCd = stringResource(R.string.social_script_perm_grant_cd, permsLabel, objectLabel, ownerLabel)
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.muteEntity(prompt.taskId, objectLabel, isObject = true)
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = blockObjectCd
                    }
                    .testTag("script_permission_block_object"),
            ) {
                Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.system_dialog_block_object))
            }
            ThemedButton(
                onClick = { host.session.ignoreScriptPermission(prompt) },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = ignorePermCd
                    }
                    .testTag("script_permission_ignore"),
            ) {
                Text(stringResource(R.string.shell_root_ignore))
            }
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.answerScriptPermission(prompt, grant = false)
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = denyPermCd
                    }
                    .testTag("script_permission_deny"),
            ) {
                Text(stringResource(R.string.social_social_and_rlva_deny))
            }
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.answerScriptPermission(prompt, grant = true)
                    }
                },
                enabled = isConnected,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = grantPermCd
                    }
                    .testTag("script_permission_grant"),
            ) {
                Text(stringResource(R.string.social_social_and_rlva_grant))
            }
        }
    }
}

@Composable
internal fun ExperiencePermissionSheetContent(
    host: ViewerHost,
    prompt: ExperiencePermissionPrompt,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    var isSubmitting by remember(prompt.experienceId) { mutableStateOf(false) }
    var actionError by remember(prompt.experienceId) { mutableStateOf<String?>(null) }

    val titleLabel = prompt.displayTitle
    val ownerLabel = prompt.displayOwner
    val objectLabel = prompt.displayObjectName
    val explanationLabel = stringResource(R.string.system_dialog_experience_permission_explanation)
    val summaryText = prompt.displayDescription
    val inlineError = actionError ?: reconnectingNotice

    fun submitDecision(decision: ExperiencePermissionDecision) {
        if (isSubmitting) return
        if (decision != ExperiencePermissionDecision.IGNORE && !isConnected) {
            actionError = disconnectedMsg
            onDisconnected(disconnectedMsg)
            return
        }
        isSubmitting = true
        actionError = null
        val _ = coroutineScope.launch {
            try {
                val result = host.session.answerExperiencePermission(prompt, decision)
                val err = result.exceptionOrNull()
                if (err != null) {
                    actionError = err.message?.takeIf { it.isNotBlank() } ?: disconnectedMsg
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                isSubmitting = false
            }
        }
    }

    SystemDialogSheetContainer(
        categoryLabel = stringResource(R.string.system_dialog_category_experience_permission),
        icon = LinkpointIcons.System.Security,
        queueSize = queueSize,
        onClose = { submitDecision(ExperiencePermissionDecision.IGNORE) },
        modifier = modifier,
        sheetTestTag = "experience_permission_banner",
        transitionAudioKey = "experience_permission:${prompt.experienceId}:${prompt.objectId}",
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "experience_permission_reconnecting_banner")
        } else if (!inlineError.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = inlineError,
                tone = StatusBadgeTone.ERROR,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("experience_permission_error"),
            )
        }
        Text(
            text = titleLabel,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.linkpointHeading(),
        )
        Text(
            text = stringResource(R.string.system_dialog_script_owner, ownerLabel),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (objectLabel.isNotBlank() && objectLabel != titleLabel) {
            Text(
                text = stringResource(R.string.system_dialog_experience_object_label, objectLabel),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (prompt.summary == null) {
            Text(
                text = stringResource(R.string.system_dialog_experience_id_label, prompt.experienceId.toString()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (summaryText.isNotBlank()) {
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        val announcementText = stringResource(
            R.string.system_dialog_experience_permission_announcement,
            titleLabel,
            ownerLabel,
            explanationLabel,
        )
        val blockContentDescription = stringResource(
            R.string.system_dialog_experience_block_cd,
            titleLabel,
            ownerLabel,
        )
        val ignoreContentDescription = stringResource(
            R.string.system_dialog_experience_ignore_cd,
            titleLabel,
            ownerLabel,
        )
        val allowContentDescription = stringResource(
            R.string.system_dialog_experience_allow_cd,
            titleLabel,
            ownerLabel,
        )
        Text(
            text = explanationLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = announcementText,
            ),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = { submitDecision(ExperiencePermissionDecision.BLOCK) },
                enabled = isConnected && !isSubmitting,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = blockContentDescription
                    }
                    .testTag("experience_permission_block"),
            ) {
                Text(
                    text = stringResource(R.string.system_dialog_experience_block),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            ThemedButton(
                onClick = { submitDecision(ExperiencePermissionDecision.IGNORE) },
                enabled = !isSubmitting,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = ignoreContentDescription
                    }
                    .testTag("experience_permission_ignore"),
            ) {
                Text(stringResource(R.string.system_dialog_experience_ignore))
            }
            ThemedButton(
                onClick = { submitDecision(ExperiencePermissionDecision.ALLOW) },
                enabled = isConnected && !isSubmitting,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = allowContentDescription
                    }
                    .testTag("experience_permission_allow"),
            ) {
                Text(stringResource(R.string.system_dialog_experience_allow))
            }
        }
    }
}

@Composable
private fun ScriptDialogSheetContent(
    host: ViewerHost,
    dialog: ScriptDialog,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val mutedIds by session.mutedIds.collectAsStateWithLifecycle()
    val muteList by session.muteList.collectAsStateWithLifecycle()
    val dialogHistory by session.dialogHistory.collectAsStateWithLifecycle()
    val recordingState by session.scriptDialogRecording.collectAsStateWithLifecycle()
    val macroReplayState by session.scriptDialogMacroReplay.collectAsStateWithLifecycle()
    val shortcutsRevision by host.scriptDialogShortcutsStore.revision.collectAsStateWithLifecycle()

    val accountScope = remember(host, isConnected) { host.activeScriptDialogAccountScope() }
    val objectShortcuts = remember(
        accountScope,
        dialog.objectId,
        dialog.objectName,
        dialog.ownerId,
        shortcutsRevision,
    ) {
        host.scriptDialogShortcutsStore.loadForDialog(
            accountScope = accountScope,
            objectId = dialog.objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
        )
    }
    val pinnedLabels = remember(objectShortcuts) { objectShortcuts.pinnedButtons.map { it.label } }

    var showHistoryTab by remember { mutableStateOf(false) }
    var showSaveMacroForm by remember { mutableStateOf(false) }
    var macroNameInput by remember { mutableStateOf("") }
    var historyMutedNotice by remember { mutableStateOf<String?>(null) }

    val activeRecording = (recordingState as? ScriptDialogRecordingState.Recording)
        ?.takeIf { it.objectId == dialog.objectId }

    val objectMuted = dialog.objectId in mutedIds ||
        muteList.any { it.type == MuteType.BY_NAME && it.name.equals(dialog.objectName, ignoreCase = true) }
    val ownerId = dialog.ownerId?.takeIf { it != UUID(0, 0) && it != session.selfId }
    val ownerMuted = ownerId != null && ownerId in mutedIds

    val objectFallback = stringResource(R.string.system_dialog_object_fallback)
    val residentFallback = stringResource(R.string.notif_fallback_resident)
    val mutedHistoryMessage = stringResource(R.string.script_dialog_history_muted_notice)
    val stalenessNotice = if (dialog.isReopenedFromHistory) {
        stringResource(R.string.script_dialog_history_staleness_notice)
    } else {
        null
    }

    SystemDialogSheetContainer(
        categoryLabel = if (dialog.isTextBox) {
            stringResource(R.string.system_dialog_category_script_text_box)
        } else {
            stringResource(R.string.system_dialog_category_script_dialog)
        },
        icon = LinkpointIcons.System.DebugConsole,
        queueSize = queueSize,
        onClose = { session.dismissDialog(dialog) },
        modifier = modifier,
        sheetTestTag = "script_dialog_card",
        transitionAudioKey = "script_dialog:${dialog.objectId}:${dialog.channel}",
    ) {
        // Stacked control row below the title bar so labels never truncate on narrow phones.
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("script_dialog_control_bar"),
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = false,
                        label = stringResource(R.string.script_dialog_tab_active),
                        testTag = "script_dialog_tab_active",
                    ),
                    ThemedSegmentedOption(
                        value = true,
                        label = stringResource(R.string.script_dialog_tab_history, dialogHistory.size),
                        testTag = "script_dialog_tab_history",
                    ),
                ),
                selectedValue = showHistoryTab,
                onSelect = { history ->
                    showHistoryTab = history
                    historyMutedNotice = null
                },
                fillMaxWidth = false,
                scrollable = false,
                compact = true,
                minTouchTargetHeight = 48.dp,
            )

            if (!showHistoryTab) {
                val activeRecordingColors = if (activeRecording != null && look.usesWireframeHudChrome) cs.opaqueContainerColors(ContainerTone.TERTIARY) else null
                ThemedSurface(
                    shape = look.chipShape,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = activeRecordingColors?.container ?: if (activeRecording != null) cs.themedSubtleContainerTint(ContainerTone.TERTIARY) else cs.surfaceContainerHigh,
                    contentColor = activeRecordingColors?.content ?: if (activeRecording != null) cs.tertiary else cs.onSurface,
                    border = look.borderStroke(color = if (activeRecording != null) cs.tertiary else cs.outlineVariant),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(look.chipShape)
                        .audioClickable(role = Role.Button) {
                            if (activeRecording == null) {
                                showSaveMacroForm = false
                                session.startScriptDialogMacroRecording(dialog)
                            } else if (activeRecording.steps.isEmpty()) {
                                session.cancelScriptDialogMacroRecording()
                                showSaveMacroForm = false
                            } else {
                                macroNameInput = activeRecording.steps.last().value.take(ScriptDialogMacroEngine.MAX_MACRO_NAME_CHARS)
                                showSaveMacroForm = true
                            }
                        }
                        .testTag("script_dialog_record_macro"),
                ) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(horizontal = look.densityTokens.controlHorizontalPadding, vertical = look.densityTokens.controlVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(look.statusDotShape)
                                .background(activeRecordingColors?.content ?: cs.tertiary)
                                .testTag("script_dialog_record_macro_dot"),
                        )
                        Text(
                            text = if (activeRecording != null) {
                                stringResource(R.string.script_dialog_recording_stop_save, activeRecording.steps.size)
                            } else {
                                stringResource(R.string.script_dialog_record_macro)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (activeRecording != null && !showHistoryTab) {
            ThemedSurface(
                shape = look.cardShape,
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerHigh,
                contentColor = cs.onSurface,
                border = look.borderStroke(color = cs.tertiary),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("script_dialog_recording_panel"),
            ) {
                Column(
                    modifier = Modifier.padding(look.densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
                ) {
                    val stepCount = activeRecording.steps.size
                    Text(
                        text = pluralStringResource(R.plurals.script_dialog_recording_banner, stepCount, stepCount, ScriptDialogMacroEngine.MAX_MACRO_STEPS),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.tertiary,
                    )
                    if (activeRecording.steps.isEmpty()) {
                        Text(
                            text = stringResource(R.string.script_dialog_recording_empty_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = activeRecording.steps.joinToString(" → ") { it.value },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showSaveMacroForm && activeRecording.steps.isNotEmpty()) {
                        ThemedTextField(
                            value = macroNameInput,
                            onValueChange = { macroNameInput = it.take(ScriptDialogMacroEngine.MAX_MACRO_NAME_CHARS) },
                            label = { Text(stringResource(R.string.script_dialog_macro_name_label)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("script_dialog_macro_name_input"),
                        )
                        ThemedFlowActionRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = look.densityTokens.itemSpacing,
                            verticalSpacing = look.densityTokens.itemSpacing,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing, Alignment.End),
                        ) {
                            ThemedButton(
                                onClick = {
                                    showSaveMacroForm = false
                                    session.cancelScriptDialogMacroRecording()
                                },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("script_dialog_macro_cancel_save"),
                            ) {
                                Text(stringResource(R.string.script_dialog_macro_cancel))
                            }
                            ThemedButton(
                                onClick = {
                                    val draft = session.finishScriptDialogMacroRecording(macroNameInput)
                                    if (draft != null) {
                                        val _ = host.scriptDialogShortcutsStore.saveMacro(
                                            accountScope = accountScope,
                                            macro = ScriptDialogMacro(
                                                id = UUID.randomUUID(),
                                                name = draft.name,
                                                objectId = draft.objectId,
                                                objectName = draft.objectName,
                                                ownerId = draft.ownerId,
                                                steps = draft.steps,
                                                updatedAtEpochMs = System.currentTimeMillis(),
                                            ),
                                        )
                                    }
                                    showSaveMacroForm = false
                                    macroNameInput = ""
                                },
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("script_dialog_macro_confirm_save"),
                            ) {
                                Text(stringResource(R.string.script_dialog_macro_save))
                            }
                        }
                    }
                }
            }
        }

        if (showHistoryTab) {
            ScriptDialogHistoryList(
                entries = dialogHistory,
                mutedNotice = historyMutedNotice,
                onReopen = { entry ->
                    if (session.reopenDialogFromHistory(entry)) {
                        historyMutedNotice = null
                        showHistoryTab = false
                    } else {
                        historyMutedNotice = mutedHistoryMessage
                    }
                },
            )
        } else {
            Text(
                text = dialog.objectName.ifBlank { objectFallback },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.linkpointHeading(),
            )
            if (dialog.ownerName.isNotBlank()) {
                Text(
                    text = stringResource(R.string.shell_root_by, dialog.ownerName),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (dialog.message.isNotBlank()) {
                TranslatableTextBlock(
                    contentKey = "script_dialog:${dialog.objectId}:${dialog.channel}:${dialog.message.hashCode()}",
                    rawText = dialog.message,
                    controller = host.chatTranslationController,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    textColor = cs.onSurface,
                    textModifier = Modifier.testTag("script_dialog_message_text"),
                )
            }
            ScriptDialogInteractionContent(
                dialog = dialog,
                worldInput = host.worldInput,
                isConnected = isConnected,
                reconnectingNotice = reconnectingNotice,
                onSelectButton = { wireIndex ->
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        val _ = session.answerDialog(dialog, wireIndex)
                    }
                },
                onSubmitText = { text ->
                    var sent = false
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        sent = session.answerDialogText(dialog, text)
                    }
                    sent
                },
                pinnedLabels = pinnedLabels,
                onTogglePin = { label ->
                    val _ = host.scriptDialogShortcutsStore.togglePinnedButton(
                        accountScope = accountScope,
                        objectId = dialog.objectId,
                        objectName = dialog.objectName,
                        ownerId = dialog.ownerId,
                        label = label,
                    )
                },
                macros = objectShortcuts.macros,
                onRunMacro = { macro ->
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        session.startScriptDialogMacroReplay(
                            macroName = macro.name,
                            steps = macro.steps,
                            activeDialog = dialog,
                        )
                    }
                },
                onDeleteMacro = { macro ->
                    val _ = host.scriptDialogShortcutsStore.deleteMacro(accountScope, macro.id)
                },
                macroReplayState = macroReplayState,
                onCancelMacroReplay = { session.cancelScriptDialogMacroReplay() },
                onDismissMacroStatus = { session.clearScriptDialogMacroReplayStatus() },
                stalenessNotice = stalenessNotice,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                            if (objectMuted) {
                                session.unmuteEntity(dialog.objectId, dialog.objectName)
                            } else {
                                session.muteEntity(dialog.objectId, dialog.objectName.ifBlank { objectFallback }, isObject = true)
                            }
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_dialog_block_object"),
                ) {
                    Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        if (objectMuted) {
                            stringResource(R.string.system_dialog_unblock_object)
                        } else {
                            stringResource(R.string.system_dialog_block_object)
                        },
                    )
                }
                if (ownerId != null) {
                    ThemedButton(
                        onClick = {
                            val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                                if (ownerMuted) {
                                    session.unmuteEntity(ownerId, dialog.ownerName)
                                } else {
                                    session.muteEntity(ownerId, dialog.ownerName.ifBlank { residentFallback }, isObject = false)
                                }
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("script_dialog_block_owner"),
                    ) {
                        Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            if (ownerMuted) {
                                stringResource(R.string.system_dialog_unblock_owner)
                            } else {
                                stringResource(R.string.system_dialog_block_owner)
                            },
                        )
                    }
                }
                ThemedButton(
                    onClick = { session.dismissDialog(dialog) },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_dialog_ignore"),
                ) {
                    Text(stringResource(R.string.shell_root_ignore))
                }
            }
        }
    }
}

@Composable
private fun ScriptDialogHistoryList(
    entries: List<ScriptDialogHistoryEntry>,
    mutedNotice: String?,
    onReopen: (ScriptDialogHistoryEntry) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val objectFallback = stringResource(R.string.system_dialog_object_fallback)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("script_dialog_history_list"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        if (!mutedNotice.isNullOrBlank()) {
            ThemedInlineStatusText(
                text = mutedNotice,
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("script_dialog_history_muted_notice"),
            )
        }
        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.script_dialog_history_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(vertical = look.densityTokens.listSpacing)
                    .testTag("script_dialog_history_empty"),
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                entries.forEachIndexed { index, entry ->
                    val outcomeLabel = when (entry.outcome) {
                        ScriptDialogHistoryOutcome.SELECTED -> stringResource(
                            R.string.script_dialog_history_outcome_selected,
                            entry.selectedResponse.orEmpty(),
                        )

                        ScriptDialogHistoryOutcome.REPLIED -> stringResource(R.string.script_dialog_history_outcome_replied)

                        ScriptDialogHistoryOutcome.DISMISSED -> stringResource(R.string.script_dialog_history_outcome_dismissed)

                        ScriptDialogHistoryOutcome.SUPERSEDED -> stringResource(R.string.script_dialog_history_outcome_superseded)
                    }
                    ThemedSurface(
                        shape = look.cardShape,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerHigh,
                        contentColor = cs.onSurface,
                        border = look.borderStroke(color = cs.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("script_dialog_history_item_$index"),
                    ) {
                        Column(
                            modifier = Modifier.padding(look.densityTokens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = entry.objectName.ifBlank { objectFallback },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(look.densityTokens.itemSpacing))
                                ThemedSurface(
                                    shape = look.badgeShape,
                                    role = ThemedSurfaceRole.BADGE,
                                    containerColor = cs.surfaceContainerLowest,
                                    contentColor = cs.onSurfaceVariant,
                                    useDefaultBorder = look.usesWireframeHudChrome,
                                    modifier = Modifier.testTag("script_dialog_history_outcome_$index"),
                                ) {
                                    Text(
                                        text = outcomeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = look.densityTokens.itemSpacing, vertical = 2.dp),
                                    )
                                }
                            }
                            if (entry.message.isNotBlank()) {
                                Text(
                                    text = entry.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                ThemedButton(
                                    onClick = { onReopen(entry) },
                                    variant = ThemedButtonVariant.TONAL,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("script_dialog_history_reopen_$index"),
                                ) {
                                    Text(stringResource(R.string.script_dialog_history_reopen))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

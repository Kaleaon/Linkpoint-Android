package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.EventHostDeckFeedback
import app.linkpoint.viewer.EventHostDeckUiState
import app.linkpoint.viewer.EventRollCallLogic
import app.linkpoint.viewer.EventSplitPayoutPrecheck
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.EventAttendeeRecord
import app.linkpoint.viewer.data.EventPayoutItem
import app.linkpoint.viewer.data.EventPayoutStatus
import app.linkpoint.viewer.data.EventRecapExporter
import app.linkpoint.viewer.data.EventSession
import app.linkpoint.viewer.data.EventWinnerRecord
import app.linkpoint.viewer.data.TipSplitPreset
import app.linkpoint.viewer.data.TipSplitRecipient
import app.linkpoint.viewer.data.TipSplitRemainderPolicy
import app.linkpoint.viewer.data.biometricPaymentConfirmEnabled
import app.linkpoint.viewer.data.biometricPaymentThresholdLinden
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnFormRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID

enum class EventHostDeckTab {
    ROLL_CALL,
    TIP_SPLIT,
}

/**
 * Unified Event Host Deck modal bottom sheet providing live parcel Roll-Call attendance,
 * dwell-filtered winner draws, live `EVENTS_AND_TIPS` tip-pot tracking, reusable venue tip-split
 * presets, sequential biometric/guardrail-protected staff payouts, and post-event recap export.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventHostDeckSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    initialTab: EventHostDeckTab = EventHostDeckTab.ROLL_CALL,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val deckState by host.eventHostDeck.state.collectAsStateWithLifecycle()
    val balance by host.session.balance.collectAsStateWithLifecycle()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val commerceRlva = rememberWorldCommerceRlvaUiState(host.session, rlvaEnabled, rlvaRestrictions)
    val guestHandoffState by host.guestHandoffState.collectAsStateWithLifecycle()
    val biometricPaymentEnabled by host.biometricPaymentConfirmEnabled.collectAsStateWithLifecycle()
    val biometricPaymentThreshold by host.biometricPaymentThresholdLinden.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()

    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }

    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    var guardrailAcknowledged by rememberSaveable { mutableStateOf(false) }
    var showEditSplitDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showGuardrailsDialog by remember { mutableStateOf(false) }
    var prizePaymentTarget by remember { mutableStateOf<PaymentTarget.Resident?>(null) }
    var localErrorBanner by remember { mutableStateOf<String?>(null) }
    var localInfoBanner by remember { mutableStateOf<String?>(null) }
    var authenticatingBiometric by remember { mutableStateOf(false) }

    val biometricAttemptGuard = remember { BiometricPaymentAttemptGuard() }

    val handleDismiss: () -> Unit = {
        biometricAttemptGuard.invalidate()
        host.eventHostDeck.haltUnsentPayouts()
        onDismiss()
    }

    DisposableEffect(lifecycleOwner, biometricAttemptGuard) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                biometricAttemptGuard.invalidate()
                authenticatingBiometric = false
                host.eventHostDeck.haltUnsentPayouts()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            biometricAttemptGuard.invalidate()
            host.eventHostDeck.haltUnsentPayouts()
        }
    }

    val activeSession = deckState.activeSession
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activeSession?.id, activeSession?.isActive) {
        if (activeSession != null && activeSession.isActive) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000L)
            }
        }
    }

    val precheck = remember(
        activeSession,
        balance,
        spendGuardrails,
        commerceRlva.payBlockedByRlva,
        guestHandoffState.active,
        isConnected,
    ) {
        host.eventHostDeck.evaluatePayoutPrecheck(
            balance = balance,
            payBlockedByRlva = commerceRlva.payBlockedByRlva,
            guestHandoffActive = guestHandoffState.active,
        )
    }

    val gateDecision = remember(
        biometricPaymentEnabled,
        precheck.remainingTotalLinden,
        biometricPaymentThreshold,
        guestHandoffState.active,
    ) {
        if (guestHandoffState.active) {
            GateDecision.BlockedByGuestHandoff
        } else {
            BiometricGatePolicy.evaluatePaymentGate(
                enabled = biometricPaymentEnabled,
                amountLinden = precheck.remainingTotalLinden,
                thresholdLinden = biometricPaymentThreshold,
                capability = BiometricGate.capability(context),
                guestHandoffActive = false,
            )
        }
    }

    val parcelLabel = activeSession?.parcelName?.ifBlank { deckState.currentParcelName }
        ?: deckState.currentParcelName.ifBlank { "—" }
    val subtitle = when {
        activeSession == null -> stringResource(R.string.event_host_deck_subtitle_idle, parcelLabel)

        activeSession.isActive -> {
            val elapsedMs = (nowMs - activeSession.startedAtMs).coerceAtLeast(0L)
            stringResource(
                R.string.event_host_deck_subtitle_live,
                parcelLabel,
                formatElapsedHhMmSs(elapsedMs),
                activeSession.activeGuestCount,
            )
        }

        else -> stringResource(
            R.string.event_host_deck_subtitle_ended,
            parcelLabel,
            activeSession.totalVisitorCount,
        )
    }

    val launchPayoutBatch: () -> Unit = {
        localErrorBanner = null
        localInfoBanner = null
        host.eventHostDeck.clearFeedback()
        val remainingFormatted = LocaleFormatters.formatLinden(precheck.remainingTotalLinden)
        val pendingCount = precheck.unpaidItems.size
        when (gateDecision) {
            GateDecision.BlockedByGuestHandoff -> {
                localErrorBanner = context.getString(R.string.guest_handoff_payment_blocked_notice)
            }

            GateDecision.AllowDirectly,
            is GateDecision.FallbackUnavailable,
            -> {
                val _ = host.eventHostDeck.launchPayoutBatch()
            }

            GateDecision.RequirePrompt -> {
                val attempt = biometricAttemptGuard.begin()
                authenticatingBiometric = true
                BiometricGate.authenticate(
                    context = context,
                    title = context.getString(R.string.event_host_deck_biometric_title, remainingFormatted),
                    subtitle = context.getString(R.string.event_host_deck_biometric_subtitle, remainingFormatted, pendingCount),
                ) { authResult ->
                    if (biometricAttemptGuard.isCurrent(attempt)) {
                        authenticatingBiometric = false
                        when (authResult) {
                            BiometricAuthResult.Succeeded,
                            is BiometricAuthResult.NotAvailable,
                            -> {
                                val _ = host.eventHostDeck.launchPayoutBatch()
                            }

                            BiometricAuthResult.Cancelled -> {
                                localErrorBanner = context.getString(R.string.commerce_linden_payment_biometric_cancelled)
                            }

                            is BiometricAuthResult.Failed -> {
                                localErrorBanner = context.getString(
                                    R.string.commerce_linden_payment_biometric_failed,
                                    authResult.message,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = handleDismiss,
        title = stringResource(R.string.event_host_deck_title),
        titleTestTag = "event_host_deck_title",
        subtitle = subtitle,
        subtitleTestTag = "event_host_deck_subtitle",
        sheetState = sheetState,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        showDragHandle = true,
        modifier = Modifier.testTag("event_host_deck_sheet"),
        footer = if (activeSession != null && selectedTab == EventHostDeckTab.TIP_SPLIT) {
            {
                EventHostDeckTipSplitFooter(
                    precheck = precheck,
                    isRunningPayouts = deckState.isRunningPayoutBatch || authenticatingBiometric,
                    guardrailAcknowledged = guardrailAcknowledged,
                    payBlockedByRlva = commerceRlva.payBlockedByRlva,
                    guestHandoffActive = guestHandoffState.active,
                    hasFailedItems = activeSession.payouts.any { it.status == EventPayoutStatus.FAILED },
                    onPayRemaining = launchPayoutBatch,
                    onExportRecap = { showExportDialog = true },
                )
            }
        } else {
            null
        },
    ) {
        EventHostDeckBody(
            deckState = deckState,
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            precheck = precheck,
            gateDecision = gateDecision,
            guardrailAcknowledged = guardrailAcknowledged,
            onGuardrailAcknowledgedChange = { guardrailAcknowledged = it },
            onAdjustGuardrails = { showGuardrailsDialog = true },
            payBlockedByRlva = commerceRlva.payBlockedByRlva,
            payBlockedMessage = commerceRlva.payBlockedMessage,
            guestHandoffActive = guestHandoffState.active,
            isConnected = isConnected,
            nowMs = nowMs,
            localErrorBanner = localErrorBanner,
            localInfoBanner = localInfoBanner,
            onStartSession = {
                localErrorBanner = null
                localInfoBanner = null
                val _ = host.eventHostDeck.startEvent()
            },
            onEndSession = {
                val _ = host.eventHostDeck.endEvent()
            },
            onSelectMinDwellMinutes = { minutes ->
                host.eventHostDeck.setMinDwellMinutes(minutes)
            },
            onToggleExcludeStaff = { exclude ->
                host.eventHostDeck.setExcludeStaff(exclude)
            },
            onToggleAttendeeStaff = { avatarId ->
                host.eventHostDeck.toggleAttendeeStaff(avatarId)
            },
            onDrawWinner = { reroll ->
                localErrorBanner = null
                val winner = host.eventHostDeck.drawWinner(reroll = reroll)
                if (winner == null) {
                    localErrorBanner = context.getString(R.string.event_host_deck_feedback_no_eligible)
                }
            },
            onAnnounceWinner = { winner ->
                val announcement = "Congratulations ${winner.displayName}! You won the roll-call draw at $parcelLabel!"
                val _ = host.eventHostDeck.announceWinnerInChat(winner.id, announcement)
            },
            onPayWinnerPrize = { winner ->
                val targetUuid = winner.avatarUuid
                if (targetUuid != null) {
                    prizePaymentTarget = PaymentTarget.Resident(
                        id = targetUuid,
                        name = winner.displayName,
                        prefilledMemo = "Event Prize ($parcelLabel)",
                    )
                }
            },
            onOpenEditSplit = { showEditSplitDialog = true },
            onOpenExportRecap = { showExportDialog = true },
        )
    }

    if (showEditSplitDialog && activeSession != null) {
        EventTipSplitEditorDialog(
            initialAdjustment = activeSession.manualTipAdjustmentLinden,
            initialPreset = deckState.loadedVenuePreset,
            parcelName = parcelLabel,
            attendees = activeSession.attendees,
            onDismiss = { showEditSplitDialog = false },
            onSave = { adjustment, preset ->
                host.eventHostDeck.setManualTipAdjustment(adjustment)
                if (preset != null) {
                    val saved = host.eventHostDeck.saveVenueSplitPreset(preset)
                    if (saved) {
                        showEditSplitDialog = false
                    } else {
                        localErrorBanner = context.getString(R.string.event_host_deck_feedback_preset_invalid)
                    }
                } else {
                    showEditSplitDialog = false
                }
            },
        )
    }

    if (showExportDialog && activeSession != null) {
        EventRecapExportDialog(
            onDismiss = { showExportDialog = false },
            onSharePlainText = {
                val text = EventRecapExporter.formatPlainText(activeSession)
                shareText(context, text, "text/plain", context.getString(R.string.event_host_deck_export_chooser_title))
                showExportDialog = false
            },
            onShareCsv = {
                val csv = EventRecapExporter.formatCsv(activeSession)
                shareText(context, csv, "text/csv", context.getString(R.string.event_host_deck_export_chooser_title))
                showExportDialog = false
            },
            onCopyPlainText = {
                val text = EventRecapExporter.formatPlainText(activeSession)
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Event Recap", text))
                localInfoBanner = context.getString(R.string.event_host_deck_feedback_copied)
                showExportDialog = false
            },
        )
    }

    if (showGuardrailsDialog) {
        SpendGuardrailsConfigDialog(
            host = host,
            initialConfig = spendGuardrails,
            onDismiss = { showGuardrailsDialog = false },
            onSave = { updated ->
                host.updateLindenSpendGuardrails(updated)
                guardrailAcknowledged = false
                showGuardrailsDialog = false
            },
        )
    }

    prizePaymentTarget?.let { target ->
        LindenPaymentModal(
            host = host,
            target = target,
            onDismiss = { prizePaymentTarget = null },
        )
    }
}

@Composable
internal fun EventHostDeckBody(
    deckState: EventHostDeckUiState,
    selectedTab: EventHostDeckTab,
    onSelectTab: (EventHostDeckTab) -> Unit,
    precheck: EventSplitPayoutPrecheck,
    gateDecision: GateDecision,
    guardrailAcknowledged: Boolean,
    onGuardrailAcknowledgedChange: (Boolean) -> Unit,
    onAdjustGuardrails: () -> Unit,
    payBlockedByRlva: Boolean,
    payBlockedMessage: String?,
    guestHandoffActive: Boolean,
    isConnected: Boolean,
    nowMs: Long,
    localErrorBanner: String?,
    localInfoBanner: String?,
    onStartSession: () -> Unit,
    onEndSession: () -> Unit,
    onSelectMinDwellMinutes: (Int) -> Unit,
    onToggleExcludeStaff: (Boolean) -> Unit,
    onToggleAttendeeStaff: (String) -> Unit,
    onDrawWinner: (reroll: Boolean) -> Unit,
    onAnnounceWinner: (EventWinnerRecord) -> Unit,
    onPayWinnerPrize: (EventWinnerRecord) -> Unit,
    onOpenEditSplit: () -> Unit,
    onOpenExportRecap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val activeSession = deckState.activeSession

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("event_host_deck_body"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        EventHostDeckSegmentedTabs(
            selectedTab = selectedTab,
            onSelectTab = onSelectTab,
        )

        val feedbackBanner = formatDeckFeedback(deckState.lastFeedback)
        if (localErrorBanner != null) {
            ThemedInlineStatusBanner(
                message = localErrorBanner,
                tone = StatusBadgeTone.ERROR,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("event_host_deck_local_error"),
            )
        } else if (feedbackBanner != null) {
            ThemedInlineStatusBanner(
                message = feedbackBanner.first,
                tone = feedbackBanner.second,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("event_host_deck_feedback_banner"),
            )
        } else if (localInfoBanner != null) {
            ThemedInlineStatusBanner(
                message = localInfoBanner,
                tone = StatusBadgeTone.POSITIVE,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("event_host_deck_local_info"),
            )
        }

        if (activeSession == null) {
            EventHostDeckIdleCard(
                parcelName = deckState.currentParcelName.ifBlank { "—" },
                onStartSession = onStartSession,
            )
        } else {
            when (selectedTab) {
                EventHostDeckTab.ROLL_CALL -> {
                    val eligibleCount = remember(
                        activeSession.attendees,
                        deckState.minDwellMinutes,
                        deckState.excludeStaff,
                        deckState.onlyCurrentlyOnParcel,
                        nowMs,
                    ) {
                        EventRollCallLogic.eligiblePool(
                            attendees = activeSession.attendees,
                            minDwellMinutes = deckState.minDwellMinutes,
                            excludeStaff = deckState.excludeStaff,
                            onlyCurrentlyOnParcel = deckState.onlyCurrentlyOnParcel,
                            nowMs = nowMs,
                        ).size
                    }
                    EventHostDeckRollCallSection(
                        session = activeSession,
                        minDwellMinutes = deckState.minDwellMinutes,
                        excludeStaff = deckState.excludeStaff,
                        eligibleCount = eligibleCount,
                        latestWinner = deckState.latestWinner,
                        isConnected = isConnected,
                        nowMs = nowMs,
                        onSelectMinDwellMinutes = onSelectMinDwellMinutes,
                        onToggleExcludeStaff = onToggleExcludeStaff,
                        onToggleAttendeeStaff = onToggleAttendeeStaff,
                        onDrawWinner = onDrawWinner,
                        onAnnounceWinner = onAnnounceWinner,
                        onPayWinnerPrize = onPayWinnerPrize,
                        onEndSession = onEndSession,
                        onExportRecap = onOpenExportRecap,
                    )
                }

                EventHostDeckTab.TIP_SPLIT -> {
                    EventHostDeckTipSplitSection(
                        session = activeSession,
                        deckState = deckState,
                        precheck = precheck,
                        gateDecision = gateDecision,
                        guardrailAcknowledged = guardrailAcknowledged,
                        onGuardrailAcknowledgedChange = onGuardrailAcknowledgedChange,
                        onAdjustGuardrails = onAdjustGuardrails,
                        payBlockedByRlva = payBlockedByRlva,
                        payBlockedMessage = payBlockedMessage,
                        guestHandoffActive = guestHandoffActive,
                        onOpenEditSplit = onOpenEditSplit,
                    )
                }
            }
        }
        Spacer(Modifier.height(look.densityTokens.compactSpacing))
    }
}

@Composable
private fun EventHostDeckSegmentedTabs(
    selectedTab: EventHostDeckTab,
    onSelectTab: (EventHostDeckTab) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_host_deck_tab_bar"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.microSpacing),
            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            SegmentedTabOption(
                label = stringResource(R.string.event_host_deck_tab_roll_call),
                selected = selectedTab == EventHostDeckTab.ROLL_CALL,
                onClick = { onSelectTab(EventHostDeckTab.ROLL_CALL) },
                testTag = "event_host_deck_tab_roll_call",
                modifier = Modifier.weight(1f),
            )
            SegmentedTabOption(
                label = stringResource(R.string.event_host_deck_tab_tip_split),
                selected = selectedTab == EventHostDeckTab.TIP_SPLIT,
                onClick = { onSelectTab(EventHostDeckTab.TIP_SPLIT) },
                testTag = "event_host_deck_tab_tip_split",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SegmentedTabOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bgColor = if (selected) cs.primary else Color.Transparent
    val fgColor = if (selected) cs.onPrimary else cs.onSurfaceVariant
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.chipShape)
            .background(bgColor)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fgColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EventHostDeckIdleCard(
    parcelName: String,
    onStartSession: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_host_deck_idle_card"),
    ) {
        Column(
            modifier = Modifier.padding(density.screenPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.event_host_deck_no_session_body, LocaleFormatters.isolateBidi(parcelName)),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = onStartSession,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_start_session_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.Play,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.event_host_deck_start_session))
            }
        }
    }
}

@Composable
private fun EventHostDeckRollCallSection(
    session: EventSession,
    minDwellMinutes: Int,
    excludeStaff: Boolean,
    eligibleCount: Int,
    latestWinner: EventWinnerRecord?,
    isConnected: Boolean,
    nowMs: Long,
    onSelectMinDwellMinutes: (Int) -> Unit,
    onToggleExcludeStaff: (Boolean) -> Unit,
    onToggleAttendeeStaff: (String) -> Unit,
    onDrawWinner: (reroll: Boolean) -> Unit,
    onAnnounceWinner: (EventWinnerRecord) -> Unit,
    onPayWinnerPrize: (EventWinnerRecord) -> Unit,
    onEndSession: () -> Unit,
    onExportRecap: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current

    // Attendance metrics strip
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_host_deck_roll_call_metrics"),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.rowVerticalPadding),
            horizontalSpacing = density.sectionSpacing,
            verticalSpacing = density.microSpacing,
        ) {
            Text(
                text = stringResource(R.string.event_host_deck_total_visitors, session.totalVisitorCount),
                style = MaterialTheme.typography.labelLarge,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(R.string.event_host_deck_on_parcel_count, session.activeGuestCount),
                style = MaterialTheme.typography.labelLarge,
                color = lp.ok,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.event_host_deck_eligible_count, eligibleCount),
                style = MaterialTheme.typography.labelLarge,
                color = cs.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }

    // Dwell filter chips + exclude staff
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        EventRollCallLogic.MIN_DWELL_PRESET_MINUTES.forEach { minutes ->
            ThemedChip(
                selected = minDwellMinutes == minutes,
                onClick = { onSelectMinDwellMinutes(minutes) },
                label = {
                    Text(
                        if (minutes == 0) {
                            stringResource(R.string.event_host_deck_dwell_all)
                        } else {
                            stringResource(R.string.event_host_deck_dwell_minutes, minutes)
                        },
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_dwell_$minutes"),
            )
        }
        ThemedChip(
            selected = excludeStaff,
            onClick = { onToggleExcludeStaff(!excludeStaff) },
            label = { Text(stringResource(R.string.event_host_deck_exclude_staff)) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("event_host_deck_exclude_staff_chip"),
        )
    }

    // Winner selection card
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        border = look.borderStroke(
            color = cs.themedBorderTint(cs.primary, alpha = 0.35f),
            containerColor = cs.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_host_deck_winner_card"),
    ) {
        Column(
            modifier = Modifier.padding(density.screenPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (latestWinner != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.Award,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.event_host_deck_winner_heading),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                        Text(
                            text = LocaleFormatters.isolateBidi(latestWinner.displayName),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("event_host_deck_winner_name"),
                        )
                    }
                    Text(
                        text = formatDwellShort(latestWinner.dwellMsAtDraw),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    ThemedButton(
                        onClick = { onAnnounceWinner(latestWinner) },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("event_host_deck_announce_winner_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.GroupNotice,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(R.string.event_host_deck_announce_winner))
                    }
                    ThemedButton(
                        onClick = { onPayWinnerPrize(latestWinner) },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("event_host_deck_pay_prize_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.PayLinden,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(R.string.event_host_deck_pay_prize))
                    }
                    ThemedButton(
                        onClick = { onDrawWinner(true) },
                        enabled = eligibleCount > 0,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("event_host_deck_draw_winner_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(R.string.event_host_deck_reroll))
                    }
                }
            } else {
                ThemedButton(
                    onClick = { onDrawWinner(false) },
                    enabled = eligibleCount > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("event_host_deck_draw_winner_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.Award,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(density.listSpacing))
                    Text(stringResource(R.string.event_host_deck_draw_winner))
                }
            }
        }
    }

    // Attendance list
    Text(
        text = stringResource(R.string.event_host_deck_attendees_heading),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = cs.onSurface,
    )
    if (session.attendees.isEmpty()) {
        Text(
            text = stringResource(R.string.event_host_deck_attendees_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("event_host_deck_attendees_empty"),
        )
    } else {
        val sortedAttendees = remember(session.attendees, nowMs) {
            session.attendees.sortedWith(
                compareByDescending<EventAttendeeRecord> { it.currentlyOnParcel }
                    .thenByDescending { it.liveDwellMs(nowMs) }
                    .thenBy { it.displayName.lowercase(Locale.ROOT) },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing)) {
            sortedAttendees.forEach { attendee ->
                val dwellMs = attendee.liveDwellMs(nowMs)
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = look.tileShape,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("event_host_deck_attendee_${attendee.avatarId}"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = density.screenPadding, vertical = density.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = LocaleFormatters.isolateBidi(attendee.displayName),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${
                                    stringResource(
                                        if (attendee.currentlyOnParcel) {
                                            R.string.event_host_deck_status_here
                                        } else {
                                            R.string.event_host_deck_status_left
                                        },
                                    )
                                } · ${formatDwellShort(dwellMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (attendee.currentlyOnParcel) lp.ok else cs.onSurfaceVariant,
                            )
                        }
                        ThemedChip(
                            selected = attendee.isStaff,
                            onClick = { onToggleAttendeeStaff(attendee.avatarId) },
                            label = { Text(stringResource(R.string.event_host_deck_staff_badge)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("event_host_deck_staff_toggle_${attendee.avatarId}"),
                        )
                    }
                }
            }
        }
    }

    // Session lifecycle footer buttons inside Roll-Call
    ThemedFlowActionRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = look.densityTokens.listSpacing,
        verticalSpacing = look.densityTokens.compactSpacing,
    ) {
        if (session.isActive) {
            ThemedButton(
                onClick = onEndSession,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_end_session_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.Stop,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(R.string.event_host_deck_end_session))
            }
        }
        ThemedButton(
            onClick = onExportRecap,
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("event_host_deck_roll_call_export_button"),
        ) {
            Text(stringResource(R.string.event_host_deck_export_recap))
        }
    }
}

@Composable
private fun EventHostDeckTipSplitSection(
    session: EventSession,
    deckState: EventHostDeckUiState,
    precheck: EventSplitPayoutPrecheck,
    gateDecision: GateDecision,
    guardrailAcknowledged: Boolean,
    onGuardrailAcknowledgedChange: (Boolean) -> Unit,
    onAdjustGuardrails: () -> Unit,
    payBlockedByRlva: Boolean,
    payBlockedMessage: String?,
    guestHandoffActive: Boolean,
    onOpenEditSplit: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val presetName = session.activePresetName ?: deckState.loadedVenuePreset?.name

    // Event Tips Collected summary strip (matches Stitch design mockup)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_host_deck_tip_pot_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.screenPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.event_host_deck_tips_collected_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = LocaleFormatters.formatLinden(session.effectiveTipPotLinden),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("event_host_deck_tip_pot_amount"),
                )
                Text(
                    text = if (!presetName.isNullOrBlank()) {
                        stringResource(
                            R.string.event_host_deck_tips_caption_with_preset,
                            session.detectedTipCount,
                            presetName,
                        )
                    } else {
                        stringResource(
                            R.string.event_host_deck_tips_caption_no_preset,
                            session.detectedTipCount,
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (session.manualTipAdjustmentLinden != 0) {
                    Text(
                        text = stringResource(
                            R.string.event_host_deck_adjustment_signed,
                            LocaleFormatters.formatSignedLinden(session.manualTipAdjustmentLinden),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                }
            }
            ThemedButton(
                onClick = onOpenEditSplit,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_edit_split_button"),
            ) {
                Text(stringResource(R.string.event_host_deck_edit_button))
            }
        }
    }

    // Stacked staff payout rows (matches Stitch design mockup)
    if (session.payouts.isEmpty()) {
        ThemedInlineStatusBanner(
            message = stringResource(R.string.event_host_deck_no_preset_hint),
            tone = StatusBadgeTone.NEUTRAL,
            modifier = Modifier.testTag("event_host_deck_no_preset_banner"),
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("event_host_deck_payout_list"),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            session.payouts.forEach { item ->
                EventPayoutRecipientRow(item = item)
            }
        }
    }

    // Safety / Guardrail / RLVa / Guest Handoff notices
    if (guestHandoffActive) {
        ThemedInlineStatusBanner(
            message = stringResource(R.string.guest_handoff_payment_blocked_notice),
            tone = StatusBadgeTone.ERROR,
            liveRegionMode = LiveRegionMode.Assertive,
            modifier = Modifier.testTag("event_host_deck_guest_handoff_blocked"),
        )
    } else if (payBlockedByRlva && !payBlockedMessage.isNullOrBlank()) {
        ThemedInlineStatusBanner(
            message = payBlockedMessage,
            tone = StatusBadgeTone.ERROR,
            liveRegionMode = LiveRegionMode.Assertive,
            modifier = Modifier.testTag("event_host_deck_rlva_blocked"),
        )
    } else if (precheck.guardrailEvaluation.hasAnyAlert) {
        SpendGuardrailBanner(
            evaluation = precheck.guardrailEvaluation,
            paymentAmount = precheck.remainingTotalLinden,
            acknowledged = guardrailAcknowledged,
            onAcknowledgedChange = onGuardrailAcknowledgedChange,
            bannerTestTag = "event_host_deck_guardrail_banner",
            ackToggleTestTag = "event_host_deck_guardrail_ack_toggle",
            onAdjustGuardrails = onAdjustGuardrails,
            adjustGuardrailsTestTag = "event_host_deck_guardrail_adjust_button",
        )
    } else if (precheck.remainingTotalLinden > 0) {
        val remainingFormatted = LocaleFormatters.formatLinden(precheck.remainingTotalLinden)
        val noteText = if (gateDecision is GateDecision.RequirePrompt) {
            stringResource(R.string.event_host_deck_guardrail_ok_biometric, remainingFormatted)
        } else {
            stringResource(R.string.event_host_deck_guardrail_ok_direct, remainingFormatted)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.microSpacing, vertical = density.microSpacing)
                .testTag("event_host_deck_guardrail_ok_note"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Locked,
                contentDescription = null,
                tint = lp.ok,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = noteText,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    } else if (session.payouts.isNotEmpty() && session.payouts.all { it.isLockedConfirmed }) {
        ThemedInlineStatusBanner(
            message = stringResource(R.string.event_host_deck_all_confirmed),
            tone = StatusBadgeTone.POSITIVE,
            modifier = Modifier.testTag("event_host_deck_all_confirmed_banner"),
        )
    }
}

@Composable
private fun EventPayoutRecipientRow(
    item: EventPayoutItem,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val rowKey = item.normalizedRecipientId ?: item.id

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_host_deck_payout_row_$rowKey"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = LocaleFormatters.isolateBidi(item.recipientName),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.event_host_deck_payout_meta,
                            item.role.ifBlank { "Staff" },
                            item.percentage,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = LocaleFormatters.formatLinden(item.amountLinden),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                    )
                    PayoutStatusPill(status = item.status, okColor = lp.ok)
                }
            }
            if (item.status == EventPayoutStatus.FAILED && !item.errorMessage.isNullOrBlank()) {
                Text(
                    text = item.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PayoutStatusPill(
    status: EventPayoutStatus,
    okColor: Color,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val (bg, fg, labelRes) = when (status) {
        EventPayoutStatus.CONFIRMED -> Triple(
            cs.themedSurfaceTint(okColor, alpha = 0.16f),
            okColor,
            R.string.event_host_deck_status_confirmed,
        )

        EventPayoutStatus.QUEUED -> Triple(
            cs.surfaceContainerHighest,
            cs.onSurfaceVariant,
            R.string.event_host_deck_status_queued,
        )

        EventPayoutStatus.SENDING -> Triple(
            cs.primaryContainer,
            cs.onPrimaryContainer,
            R.string.event_host_deck_status_sending,
        )

        EventPayoutStatus.FAILED -> Triple(
            cs.errorContainer,
            cs.onErrorContainer,
            R.string.event_host_deck_status_failed,
        )
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = bg,
        contentColor = fg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = density.compactSpacing, vertical = density.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            if (status == EventPayoutStatus.CONFIRMED) {
                Icon(
                    imageVector = LinkpointIcons.Status.CheckCircle,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            )
        }
    }
}

@Composable
internal fun EventHostDeckTipSplitFooter(
    precheck: EventSplitPayoutPrecheck,
    isRunningPayouts: Boolean,
    guardrailAcknowledged: Boolean,
    payBlockedByRlva: Boolean,
    guestHandoffActive: Boolean,
    hasFailedItems: Boolean,
    onPayRemaining: () -> Unit,
    onExportRecap: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val canClickPay = precheck.canExecute &&
        !isRunningPayouts &&
        !payBlockedByRlva &&
        !guestHandoffActive &&
        (!precheck.guardrailEvaluation.requiresExplicitConfirmation || guardrailAcknowledged)
    val remainingFormatted = LocaleFormatters.formatLinden(precheck.remainingTotalLinden)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_host_deck_tip_split_footer"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThemedHorizontalDivider()
        ThemedButton(
            onClick = onPayRemaining,
            enabled = canClickPay,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("event_host_deck_pay_remaining_button"),
        ) {
            Text(
                text = when {
                    isRunningPayouts -> stringResource(R.string.event_host_deck_sending_payouts)

                    hasFailedItems && precheck.remainingTotalLinden > 0 ->
                        stringResource(R.string.event_host_deck_retry_failed, remainingFormatted)

                    else -> stringResource(R.string.event_host_deck_pay_remaining, remainingFormatted)
                },
                fontWeight = FontWeight.Bold,
            )
        }
        ThemedButton(
            onClick = onExportRecap,
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("event_host_deck_export_recap_button"),
        ) {
            Text(stringResource(R.string.event_host_deck_export_recap))
        }
    }
}

private data class EditableRecipientRow(
    val id: String,
    val displayName: String,
    val role: String,
    val percentageText: String,
)

@Composable
private fun EventTipSplitEditorDialog(
    initialAdjustment: Int,
    initialPreset: TipSplitPreset?,
    parcelName: String,
    attendees: List<EventAttendeeRecord>,
    onDismiss: () -> Unit,
    onSave: (adjustmentLinden: Int, preset: TipSplitPreset?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    var adjustmentText by remember { mutableStateOf(initialAdjustment.toString()) }
    var presetName by remember {
        mutableStateOf(initialPreset?.name ?: "$parcelName Split")
    }
    var remainderPolicy by remember {
        mutableStateOf(initialPreset?.remainderPolicy ?: TipSplitRemainderPolicy.PRIMARY_RECIPIENT)
    }
    var rows by remember {
        mutableStateOf(
            initialPreset?.recipients?.map {
                EditableRecipientRow(
                    id = it.recipientId.orEmpty(),
                    displayName = it.name,
                    role = it.role,
                    percentageText = it.percentage.toString(),
                )
            } ?: emptyList(),
        )
    }
    val totalPercent = rows.sumOf { it.percentageText.trim().toIntOrNull() ?: 0 }
    val allValidRows = rows.isNotEmpty() &&
        totalPercent == 100 &&
        rows.all {
            it.displayName.isNotBlank() &&
                runCatching { UUID.fromString(it.id.trim()) }.isSuccess &&
                (it.percentageText.trim().toIntOrNull() ?: 0) > 0
        }

    ThemedDialog(
        title = stringResource(R.string.event_host_deck_edit_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                enabled = rows.isEmpty() || allValidRows,
                onClick = {
                    val parsedAdj = adjustmentText.trim().toIntOrNull() ?: 0
                    val builtPreset = if (rows.isNotEmpty() && allValidRows) {
                        TipSplitPreset(
                            name = presetName.trim().ifBlank { "$parcelName Split" },
                            recipients = rows.map { row ->
                                TipSplitRecipient(
                                    name = row.displayName.trim(),
                                    recipientId = row.id.trim(),
                                    role = row.role.trim().ifBlank { "Staff" },
                                    percentage = row.percentageText.trim().toInt(),
                                )
                            },
                            remainderPolicy = remainderPolicy,
                        )
                    } else {
                        null
                    }
                    onSave(parsedAdj, builtPreset)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_save_preset_button"),
            ) {
                Text(stringResource(R.string.event_host_deck_save_preset))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.event_host_deck_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = adjustmentText,
                onValueChange = { adjustmentText = it },
                label = { Text(stringResource(R.string.event_host_deck_adjustment_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("event_host_deck_adjustment_input"),
            )
            ThemedTextField(
                value = presetName,
                onValueChange = { presetName = it },
                label = { Text(stringResource(R.string.event_host_deck_preset_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("event_host_deck_preset_name_input"),
            )
            Text(
                text = stringResource(R.string.event_host_deck_remainder_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                ThemedChip(
                    selected = remainderPolicy == TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
                    onClick = { remainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT },
                    label = { Text(stringResource(R.string.event_host_deck_remainder_primary)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                ThemedChip(
                    selected = remainderPolicy == TipSplitRemainderPolicy.HOST,
                    onClick = { remainderPolicy = TipSplitRemainderPolicy.HOST },
                    label = { Text(stringResource(R.string.event_host_deck_remainder_host)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                ThemedChip(
                    selected = remainderPolicy == TipSplitRemainderPolicy.FIRST_RECIPIENT,
                    onClick = { remainderPolicy = TipSplitRemainderPolicy.FIRST_RECIPIENT },
                    label = { Text(stringResource(R.string.event_host_deck_remainder_first)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }

            rows.forEachIndexed { index, row ->
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = look.tileShape,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(look.densityTokens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedTextField(
                                value = row.displayName,
                                onValueChange = { updated ->
                                    rows = rows.toMutableList().also { it[index] = row.copy(displayName = updated) }
                                },
                                label = { Text(stringResource(R.string.event_host_deck_recipient_name_label)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            ThemedIconButton(
                                onClick = {
                                    rows = rows.toMutableList().also { it.removeAt(index) }
                                },
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.DeleteOutline,
                                    contentDescription = stringResource(R.string.event_host_deck_remove_recipient_cd),
                                )
                            }
                        }
                        AdaptiveTwoColumnFormRow(
                            firstWeight = 2f,
                            secondWeight = 1f,
                            horizontalSpacing = look.densityTokens.listSpacing,
                            first = { fieldModifier ->
                                ThemedTextField(
                                    value = row.role,
                                    onValueChange = { updated ->
                                        rows = rows.toMutableList().also { it[index] = row.copy(role = updated) }
                                    },
                                    label = { Text(stringResource(R.string.event_host_deck_recipient_role_label)) },
                                    singleLine = true,
                                    modifier = fieldModifier,
                                )
                            },
                            second = { fieldModifier ->
                                ThemedTextField(
                                    value = row.percentageText,
                                    onValueChange = { updated ->
                                        rows = rows.toMutableList().also { it[index] = row.copy(percentageText = updated) }
                                    },
                                    label = { Text(stringResource(R.string.event_host_deck_recipient_percent_label)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = fieldModifier,
                                )
                            },
                        )
                        ThemedTextField(
                            value = row.id,
                            onValueChange = { updated ->
                                rows = rows.toMutableList().also { it[index] = row.copy(id = updated) }
                            },
                            label = { Text(stringResource(R.string.event_host_deck_recipient_uuid_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (rows.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.event_host_deck_percentage_total, totalPercent),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (totalPercent == 100) cs.primary else cs.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        rows = rows + EditableRecipientRow(
                            id = "",
                            displayName = "",
                            role = if (rows.isEmpty()) "DJ" else "Host",
                            percentageText = if (rows.isEmpty()) "100" else "0",
                        )
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(look.densityTokens.microSpacing))
                    Text(stringResource(R.string.event_host_deck_add_recipient))
                }
                val candidateAttendee = attendees.firstOrNull { att ->
                    rows.none { it.id.equals(att.avatarId, ignoreCase = true) }
                }
                if (candidateAttendee != null) {
                    ThemedButton(
                        onClick = {
                            rows = rows + EditableRecipientRow(
                                id = candidateAttendee.avatarId,
                                displayName = candidateAttendee.displayName,
                                role = if (rows.isEmpty()) "DJ" else "Host",
                                percentageText = if (rows.isEmpty()) "100" else "0",
                            )
                        },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.event_host_deck_pick_from_parcel))
                    }
                }
            }
        }
    }
}

@Composable
private fun EventRecapExportDialog(
    onDismiss: () -> Unit,
    onSharePlainText: () -> Unit,
    onShareCsv: () -> Unit,
    onCopyPlainText: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    ThemedDialog(
        title = stringResource(R.string.event_host_deck_export_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.event_host_deck_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedButton(
                onClick = onSharePlainText,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_export_text_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Share,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.event_host_deck_export_text))
            }
            ThemedButton(
                onClick = onShareCsv,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_export_csv_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Share,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.event_host_deck_export_csv))
            }
            ThemedButton(
                onClick = onCopyPlainText,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_host_deck_export_copy_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.event_host_deck_copy_text))
            }
        }
    }
}

@Composable
private fun formatDeckFeedback(feedback: EventHostDeckFeedback?): Pair<String, StatusBadgeTone>? = when (feedback) {
    null -> null

    is EventHostDeckFeedback.WinnerAnnounced ->
        stringResource(R.string.event_host_deck_feedback_winner_announced, feedback.winnerName) to StatusBadgeTone.POSITIVE

    EventHostDeckFeedback.AnnouncementBlockedByRlva ->
        stringResource(R.string.event_host_deck_feedback_chat_blocked) to StatusBadgeTone.WARNING

    EventHostDeckFeedback.NotConnected ->
        stringResource(R.string.event_host_deck_feedback_chat_blocked) to StatusBadgeTone.WARNING

    is EventHostDeckFeedback.PresetSaved ->
        stringResource(R.string.event_host_deck_feedback_preset_saved, feedback.presetName) to StatusBadgeTone.POSITIVE

    is EventHostDeckFeedback.BatchCompleted ->
        stringResource(
            R.string.event_host_deck_feedback_batch_completed,
            feedback.confirmedCount,
            LocaleFormatters.formatInteger(feedback.confirmedCount),
        ) to StatusBadgeTone.POSITIVE

    is EventHostDeckFeedback.BatchPausedOnFailure ->
        stringResource(
            R.string.event_host_deck_feedback_batch_partial,
            0,
            1,
            0,
        ) to StatusBadgeTone.WARNING

    EventHostDeckFeedback.BatchHaltedOnBackground ->
        stringResource(
            R.string.event_host_deck_feedback_batch_halted,
            0,
            1,
        ) to StatusBadgeTone.WARNING
}

private fun shareText(context: Context, body: String, mimeType: String, chooserTitle: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_TEXT, body)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val _ = runCatching { context.startActivity(chooser) }
}

private fun formatElapsedHhMmSs(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}

@Composable
internal fun EventHostDeckRadarChip(
    host: ViewerHost,
    onOpen: () -> Unit,
) {
    val eventDeckState by host.eventHostDeck.state.collectAsStateWithLifecycle()
    val eventLive = eventDeckState.activeSession?.isActive == true
    ThemedChip(
        label = stringResource(
            if (eventLive) {
                R.string.event_host_deck_chip_live_label
            } else {
                R.string.event_host_deck_chip_label
            },
        ),
        icon = LinkpointIcons.World.Event,
        checked = eventLive,
        // ui-audio-quiet: opening event host deck sheet emits modal transition audio
        playInteractionSound = false,
        onClick = onOpen,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("radar_event_host_deck_chip"),
    )
}

private fun formatDwellShort(dwellMs: Long): String {
    val totalSeconds = (dwellMs / 1_000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%dm %02ds", minutes, seconds)
}

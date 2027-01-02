package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.viewer.CompanionAltState
import app.linkpoint.viewer.CompanionInboxItem
import app.linkpoint.viewer.CompanionStartResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccountRoleBadgePill
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.hairlineChipTabUnderline
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberResolvedAccountAccentColor
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveAccountAccentContainerColor
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.themedInteractiveState
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Host-bound modal bottom sheet displaying headless companion alt tabs, per-alt Promote to 3D and
 * Disconnect actions, unified inbox feed (payments, inventory offers, group notices, IMs), and an
 * inline IM reply composer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AltMonitorBottomSheet(
    host: ViewerHost,
    onManageAlts: () -> Unit,
    onPromoteAlt: (SavedAccountProfile) -> Unit,
    onReconnectAlt: (SavedAccountProfile, (CompanionStartResult) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val alts by host.companionAlts.collectAsStateWithLifecycle()
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val selectedScope by host.selectedCompanionAccountScope.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = stringResource(ViewerResourceBridge.stringResByName("alt_monitor_title", "Alt Monitor")),
        sheetState = sheetState,
        delegateHeaderFocus = true,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("alt_monitor_bottom_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        AltMonitorSheetContent(
            alts = alts,
            savedAccounts = savedAccounts,
            selectedAccountScope = selectedScope,
            onSelectAlt = host::selectCompanionAlt,
            onManageAlts = {
                onDismiss()
                onManageAlts()
            },
            onClose = onDismiss,
            onPromoteTo3d = onPromoteAlt,
            onDisconnect = host::disconnectCompanionAccount,
            onAcceptOffer = { scopeKey, offerId ->
                host.acceptCompanionInventoryOffer(scopeKey, offerId)
            },
            onDeclineOffer = { scopeKey, offerId ->
                host.declineCompanionInventoryOffer(scopeKey, offerId)
            },
            onSelectReplyPeer = host::selectCompanionReplyTarget,
            onSendReply = { scopeKey, peerId, text, peerName ->
                host.sendCompanionInstantMessage(scopeKey, peerId, text, peerName)
            },
            onReconnect = onReconnectAlt,
        )
    }
}

/**
 * Stateless presentation of the Alt Monitor bottom sheet matching the approved dark-theme
 * design specification. Kept decoupled from [ViewerHost] for deterministic Robolectric testing.
 */
@Composable
fun AltMonitorSheetContent(
    alts: List<CompanionAltState>,
    selectedAccountScope: String?,
    onSelectAlt: (String) -> Unit,
    onManageAlts: () -> Unit,
    onClose: () -> Unit,
    onPromoteTo3d: (SavedAccountProfile) -> Unit,
    onDisconnect: (String) -> Unit,
    onAcceptOffer: (accountScope: String, offerId: UUID) -> Boolean,
    onDeclineOffer: (accountScope: String, offerId: UUID) -> Boolean,
    onSelectReplyPeer: (accountScope: String, peerId: UUID, peerName: String) -> Unit,
    onSendReply: (accountScope: String, peerId: UUID, text: String, peerName: String?) -> Boolean,
    modifier: Modifier = Modifier,
    savedAccounts: List<SavedAccountProfile> = emptyList(),
    onReconnect: (profile: SavedAccountProfile, onResult: (CompanionStartResult) -> Unit) -> Unit = { _, _ -> },
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val selectedAlt = alts.firstOrNull { it.accountScope == selectedAccountScope } ?: alts.firstOrNull()
    val selectedAltScope = selectedAlt?.accountScope
    val currentSelectedScope by rememberUpdatedState(selectedAltScope)
    var composerText by rememberSaveable(selectedAltScope) { mutableStateOf("") }
    var actionErrorMessage by rememberSaveable(selectedAltScope, stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    var pendingDisconnectAlt by remember(selectedAltScope) { mutableStateOf<CompanionAltState?>(null) }

    val offerAcceptFailedError = UiText.StringResource(FeatureWorldToolsR.string.alt_monitor_offer_accept_failed)
    val offerDeclineFailedError = UiText.StringResource(FeatureWorldToolsR.string.alt_monitor_offer_decline_failed)
    val replyFailedError = UiText.StringResource(FeatureWorldToolsR.string.alt_monitor_reply_failed)
    val reconnectMissingPasswordError = UiText.StringResource(FeatureWorldToolsR.string.alt_monitor_reconnect_missing_password)
    val reconnectTosError = UiText.StringResource(
        ViewerResourceBridge.stringResByName("social_alt_monitor_tos_required", "Accept this grid’s Terms of Service before monitoring."),
    )
    val reconnectMatchesPrimaryError = UiText.StringResource(FeatureWorldToolsR.string.alt_monitor_reconnect_matches_primary)
    val reconnectFailedError = UiText.StringResource(FeatureWorldToolsR.string.alt_monitor_reconnect_failed)

    val altSelectorStrip: @Composable (Modifier) -> Unit = { stripModifier ->
        if (alts.isNotEmpty() && selectedAlt != null) {
            AltMonitorSelectorStrip(
                alts = alts,
                selectedAlt = selectedAlt,
                savedAccounts = savedAccounts,
                onSelectAlt = onSelectAlt,
                modifier = stripModifier,
            )
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val scrollTabsWithFeed = shouldScrollAltMonitorTabsWithFeed(
            hasBoundedHeight = constraints.hasBoundedHeight,
            availableHeight = maxHeight,
        )

        ViewportBoundedSheetBody(
            modifier = Modifier.testTag("alt_monitor_sheet_content"),
            maxHeight = 760.dp,
            horizontalPadding = 0.dp,
            header = {
                // Sheet Header: "Alt Monitor" + "Manage Alts" + Close icon button
                AdaptiveCompactEntityHeader(
                    modifier = Modifier.padding(horizontal = density.screenPadding, vertical = density.compactSpacing),
                    horizontalSpacing = density.compactSpacing,
                    verticalSpacing = density.microSpacing,
                    trailingSpacing = density.microSpacing,
                    title = {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("alt_monitor_title", "Alt Monitor")),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            modifier = Modifier
                                .linkpointHeading()
                                .testTag("alt_monitor_header_title"),
                        )
                    },
                    trailing = {
                        ThemedButton(
                            onClick = onManageAlts,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("alt_monitor_manage_alts_button"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.alt_monitor_manage_alts))
                        }
                        ThemedIconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("alt_monitor_close_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureWorldToolsR.string.alt_monitor_close_cd),
                                tint = cs.onSurfaceVariant,
                            )
                        }
                    },
                )

                if (!scrollTabsWithFeed) {
                    altSelectorStrip(
                        Modifier
                            .padding(horizontal = density.screenPadding)
                            .padding(bottom = density.compactSpacing),
                    )
                }
            },
            body = { listModifier ->
                if (alts.isEmpty() || selectedAlt == null) {
                    Box(
                        modifier = listModifier
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = density.screenPadding, vertical = density.screenPadding)
                            .testTag("alt_monitor_empty_alts"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("alt_monitor_empty_alts", "No companion alts are connected. Tap Manage Alts to monitor up to 2 alts in the background.")),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    val resolvedActionError = actionErrorMessage?.asString()
                    // Scrollable Unified Inbox Feed (includes action bar, inline error banners, and
                    // on compact heights the alt selector strip so the feed keeps positive height).
                    LazyColumn(
                        modifier = listModifier.testTag("alt_monitor_inbox_feed"),
                        contentPadding = PaddingValues(
                            horizontal = density.screenPadding,
                            vertical = density.compactSpacing,
                        ),
                        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                    ) {
                        if (scrollTabsWithFeed) {
                            item(key = "alt_monitor_tab_strip") {
                                altSelectorStrip(Modifier)
                            }
                        }
                        item(key = "alt_monitor_action_bar") {
                            // Compact Action Bar for Selected Alt
                            ThemedSurface(
                                containerColor = cs.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("alt_monitor_action_bar"),
                            ) {
                                val frostedCs = MaterialTheme.colorScheme
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = density.listSpacing, vertical = density.compactSpacing),
                                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                                ) {
                                    Text(
                                        text = "${selectedAlt.profile.residentName} · ${selectedAlt.gridLabel}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = frostedCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("alt_monitor_selected_label"),
                                    )
                                    ThemedFlowActionRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalSpacing = density.compactSpacing,
                                        verticalSpacing = density.compactSpacing,
                                    ) {
                                        ThemedButton(
                                            onClick = { onPromoteTo3d(selectedAlt.profile) },
                                            variant = ThemedButtonVariant.PRIMARY,
                                            contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.compactSpacing),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("alt_monitor_promote_button"),
                                        ) {
                                            Text(
                                                text = stringResource(FeatureWorldToolsR.string.alt_monitor_promote_to_3d),
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        ThemedButton(
                                            onClick = { pendingDisconnectAlt = selectedAlt },
                                            variant = ThemedButtonVariant.OUTLINED,
                                            contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.compactSpacing),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("alt_monitor_disconnect_button"),
                                        ) {
                                            Text(
                                                text = stringResource(FeatureWorldToolsR.string.alt_monitor_disconnect),
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Connection error banner if login failed
                        selectedAlt.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                            item(key = "alt_monitor_error_banner") {
                                ThemedInlineStatusBanner(
                                    message = err,
                                    tone = StatusBadgeTone.ERROR,
                                    modifier = Modifier.testTag("alt_monitor_error_banner"),
                                    bottomAction = if (selectedAlt.connectionState == ConnectionState.DISCONNECTED) {
                                        {
                                            ThemedButton(
                                                onClick = {
                                                    val targetScope = selectedAlt.accountScope
                                                    onReconnect(selectedAlt.profile) { result ->
                                                        if (currentSelectedScope == targetScope) {
                                                            actionErrorMessage = when (result) {
                                                                is CompanionStartResult.Started,
                                                                is CompanionStartResult.AlreadyActive,
                                                                -> null

                                                                CompanionStartResult.MissingSavedPassword -> reconnectMissingPasswordError

                                                                CompanionStartResult.TermsNotAccepted -> reconnectTosError

                                                                CompanionStartResult.MatchesPrimaryAccount -> reconnectMatchesPrimaryError

                                                                CompanionStartResult.LimitReached -> reconnectFailedError
                                                            }
                                                        }
                                                    }
                                                },
                                                variant = ThemedButtonVariant.PRIMARY,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("alt_monitor_retry_button"),
                                            ) {
                                                Text(stringResource(FeatureWorldToolsR.string.alt_monitor_retry_connect))
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }

                        // Inline action error banner for failed offers, IMs, or reconnect attempts
                        resolvedActionError?.takeIf { it.isNotBlank() }?.let { err ->
                            item(key = "alt_monitor_action_error_banner") {
                                ThemedInlineStatusBanner(
                                    message = err,
                                    tone = StatusBadgeTone.ERROR,
                                    modifier = Modifier.testTag("alt_monitor_action_error_banner"),
                                    trailingAction = {
                                        ThemedIconButton(
                                            onClick = { actionErrorMessage = null },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("alt_monitor_action_error_dismiss"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.Close,
                                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_dismiss_error_cd", "Dismiss error")),
                                                tint = cs.error,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                        if (selectedAlt.items.isEmpty()) {
                            item(key = "alt_monitor_empty_inbox") {
                                Text(
                                    text = stringResource(
                                        FeatureWorldToolsR.string.alt_monitor_empty_inbox,
                                        LocaleFormatters.isolateBidi(selectedAlt.profile.residentName),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = density.screenPadding)
                                        .testTag("alt_monitor_empty_inbox_text"),
                                )
                            }
                        } else {
                            items(
                                items = selectedAlt.items,
                                key = { "${selectedAlt.accountScope}:${it.itemKey}" },
                            ) { item ->
                                when (item) {
                                    is CompanionInboxItem.Payment -> PaymentInboxCard(item)

                                    is CompanionInboxItem.InventoryOffer -> InventoryOfferInboxCard(
                                        item = item,
                                        onAccept = {
                                            if (onAcceptOffer(selectedAlt.accountScope, item.offer.id)) {
                                                actionErrorMessage = null
                                            } else {
                                                actionErrorMessage = offerAcceptFailedError
                                            }
                                        },
                                        onDecline = {
                                            if (onDeclineOffer(selectedAlt.accountScope, item.offer.id)) {
                                                actionErrorMessage = null
                                            } else {
                                                actionErrorMessage = offerDeclineFailedError
                                            }
                                        },
                                    )

                                    is CompanionInboxItem.GroupNoticeItem -> GroupNoticeInboxCard(item)

                                    is CompanionInboxItem.InstantMessage -> InstantMessageInboxCard(
                                        item = item,
                                        isSelectedReplyTarget = !item.isOutgoing &&
                                            (item.senderId ?: item.sessionId) == selectedAlt.selectedReplyPeerId,
                                        onSelectReply = {
                                            val targetId = item.senderId ?: item.sessionId
                                            if (!item.isOutgoing && targetId != null) {
                                                onSelectReplyPeer(selectedAlt.accountScope, targetId, item.senderName)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            },
            footer = if (alts.isNotEmpty() && selectedAlt != null) {
                {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    // Pinned Single-Line Inline Reply Composer
                    val replyPeerId = selectedAlt.selectedReplyPeerId
                    val replyPeerName = selectedAlt.selectedReplyPeerName
                    val canReply = selectedAlt.connectionState == ConnectionState.CONNECTED && replyPeerId != null
                    val submitReply = {
                        val trimmed = composerText.trim()
                        if (selectedAlt.connectionState == ConnectionState.CONNECTED && replyPeerId != null && trimmed.isNotEmpty()) {
                            if (onSendReply(selectedAlt.accountScope, replyPeerId, trimmed, replyPeerName)) {
                                composerText = ""
                                actionErrorMessage = null
                            } else {
                                actionErrorMessage = replyFailedError
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainer)
                            .padding(horizontal = density.screenPadding, vertical = density.listSpacing)
                            .testTag("alt_monitor_composer_bar"),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        if (replyPeerName != null) {
                            Text(
                                text = stringResource(
                                    FeatureWorldToolsR.string.alt_monitor_reply_to_hint,
                                    LocaleFormatters.isolateBidi(replyPeerName),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            ThemedTextField(
                                value = composerText,
                                onValueChange = {
                                    composerText = it
                                    actionErrorMessage = null
                                },
                                enabled = canReply,
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        text = if (replyPeerId != null) {
                                            stringResource(
                                                FeatureWorldToolsR.string.alt_monitor_reply_placeholder,
                                                LocaleFormatters.isolateBidi(selectedAlt.profile.residentName),
                                            )
                                        } else {
                                            stringResource(
                                                FeatureWorldToolsR.string.alt_monitor_reply_no_thread,
                                                LocaleFormatters.isolateBidi(selectedAlt.profile.residentName),
                                            )
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                accessibilityLabel = if (replyPeerId != null) {
                                    stringResource(
                                        FeatureWorldToolsR.string.alt_monitor_reply_placeholder,
                                        LocaleFormatters.isolateBidi(selectedAlt.profile.residentName),
                                    )
                                } else {
                                    stringResource(
                                        FeatureWorldToolsR.string.alt_monitor_reply_no_thread,
                                        LocaleFormatters.isolateBidi(selectedAlt.profile.residentName),
                                    )
                                },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { submitReply() }),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("alt_monitor_composer_input"),
                            )
                            ThemedIconButton(
                                onClick = submitReply,
                                enabled = canReply && composerText.isNotBlank(),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(LocalLinkpointLook.current.badgeShape)
                                    .background(
                                        if (canReply && composerText.isNotBlank()) {
                                            cs.primaryContainer
                                        } else {
                                            cs.surfaceContainerHigh
                                        },
                                    )
                                    .testTag("alt_monitor_composer_send"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Comms.Send,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.alt_monitor_send_cd),
                                    tint = if (canReply && composerText.isNotBlank()) {
                                        cs.onPrimaryContainer
                                    } else {
                                        cs.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                null
            },
        )
    }

    pendingDisconnectAlt?.let { targetAlt ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.alt_monitor_disconnect_confirm_title),
            message = stringResource(
                FeatureWorldToolsR.string.alt_monitor_disconnect_confirm_body,
                LocaleFormatters.isolateBidi(targetAlt.profile.residentName),
            ),
            confirmLabel = stringResource(FeatureWorldToolsR.string.alt_monitor_disconnect),
            onConfirm = {
                pendingDisconnectAlt = null
                onDisconnect(targetAlt.accountScope)
            },
            onDismiss = { pendingDisconnectAlt = null },
            confirmTestTag = "alt_monitor_disconnect_confirm",
            dismissTestTag = "alt_monitor_disconnect_cancel",
        )
    }
}

@Composable
private fun PaymentInboxCard(item: CompanionInboxItem.Payment) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val notice = item.notice
    val isIncoming = notice.direction == PaymentDirection.INCOMING
    val badgeLabel = stringResource(
        if (isIncoming) FeatureWorldToolsR.string.alt_monitor_payment_received else FeatureWorldToolsR.string.alt_monitor_payment_sent,
    )
    val detail = notice.description.ifBlank { notice.simulatorMessage }.trim()
    val bodyLine = buildString {
        append("L$ ")
        append(notice.amount)
        if (notice.targetName.isNotBlank()) {
            append(" · ")
            append(notice.targetName)
        }
        if (detail.isNotEmpty()) {
            append(" — ")
            append(detail)
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.themedSubtleContainerTint(ContainerTone.SECONDARY),
        border = look.borderStroke(color = cs.secondary),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("alt_monitor_payment_${notice.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.screenPadding),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(LocalLinkpointLook.current.badgeShape)
                    .background(contentCs.themedSubtleContainerTint(ContainerTone.SECONDARY)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.Currency,
                    contentDescription = null,
                    tint = contentCs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.6f,
                    valueWeight = 0.4f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    label = { labelModifier ->
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.secondary,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = formatCompactTime(item.timestampMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = valueModifier,
                        )
                    },
                )
                Text(
                    text = bodyLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                )
            }
        }
    }
}

@Composable
private fun InventoryOfferInboxCard(
    item: CompanionInboxItem.InventoryOffer,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val offer = item.offer

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("alt_monitor_offer_${offer.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.screenPadding,
                    ),
                    vertical = density.screenPadding,
                ),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(LocalLinkpointLook.current.badgeShape)
                    .background(contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Object,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.alt_monitor_inventory_offer),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.primary,
                )
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.alt_monitor_inventory_offer_body,
                        LocaleFormatters.isolateBidi(offer.fromName),
                        LocaleFormatters.isolateBidi(offer.text),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                )
                ThemedFlowActionRow(
                    horizontalSpacing = density.compactSpacing,
                    verticalSpacing = density.compactSpacing,
                ) {
                    ThemedButton(
                        onClick = onAccept,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("alt_monitor_offer_accept_${offer.id}"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.alt_monitor_accept))
                    }
                    ThemedButton(
                        onClick = onDecline,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("alt_monitor_offer_decline_${offer.id}"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.alt_monitor_decline))
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupNoticeInboxCard(item: CompanionInboxItem.GroupNoticeItem) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val notice = item.notice

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("alt_monitor_notice_${notice.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.screenPadding,
                    ),
                    vertical = density.screenPadding,
                ),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(LocalLinkpointLook.current.badgeShape)
                    .background(contentCs.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Comms.GroupNotice,
                    contentDescription = null,
                    tint = contentCs.tertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = notice.groupName.ifBlank { stringResource(FeatureWorldToolsR.string.alt_monitor_group_notice) },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatCompactTime(item.timestampMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                if (notice.subject.isNotBlank()) {
                    Text(
                        text = notice.subject,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                    )
                }
                if (notice.body.isNotBlank()) {
                    Text(
                        text = notice.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun InstantMessageInboxCard(
    item: CompanionInboxItem.InstantMessage,
    isSelectedReplyTarget: Boolean,
    onSelectReply: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val requestedContainerColor = when {
        item.isOutgoing -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        isSelectedReplyTarget -> cs.surfaceContainerHigh
        else -> cs.surfaceContainer
    }
    val resolvedContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = requestedContainerColor,
        parentTonalTier = LocalTonalContainerTier.current,
    )

    ThemedSurface(
        onClick = onSelectReply,
        enabled = !item.isOutgoing,
        role = ThemedSurfaceRole.CARD,
        containerColor = requestedContainerColor,
        borderColor = if (isSelectedReplyTarget || item.isOutgoing) cs.primary else null,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { role = Role.Button }
            .testTag("alt_monitor_im_${item.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = look,
                        defaultHorizontal = density.screenPadding,
                        containerColor = resolvedContainerColor,
                    ),
                    vertical = density.screenPadding,
                ),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(LocalLinkpointLook.current.badgeShape)
                    .background(
                        if (item.isOutgoing) {
                            contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY)
                        } else {
                            contentCs.surfaceContainerHigh
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Chat,
                    contentDescription = null,
                    tint = if (item.isOutgoing) contentCs.primary else contentCs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (item.isOutgoing) {
                            stringResource(FeatureWorldToolsR.string.alt_monitor_you_label)
                        } else {
                            item.senderName
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.isOutgoing) contentCs.primary else contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatCompactTime(item.timestampMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (item.isOutgoing) contentCs.onSurface else contentCs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AltMonitorSelectorStrip(
    alts: List<CompanionAltState>,
    selectedAlt: CompanionAltState,
    savedAccounts: List<SavedAccountProfile>,
    onSelectAlt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    // Two-Pill Alt Selector Strip
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup()
            .testTag("alt_monitor_tab_strip"),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        alts.forEach { alt ->
            val isSelected = alt.accountScope == selectedAlt.accountScope
            val resolvedProfile = savedAccounts.firstOrNull {
                it.normalizedIdentity() == alt.accountScope
            } ?: alt.profile
            val tabBaseSurface = if (isSelected) cs.surfaceContainerHigh else cs.surfaceContainer
            val accentColor = rememberResolvedAccountAccentColor(
                accent = resolvedProfile.resolvedAccentColor(),
                surfaceColor = tabBaseSurface,
            )
            val roleBadge = resolvedProfile.sanitizedRoleBadge()
            val statusLabel = altConnectionLabel(alt.connectionState)
            val statusSummary = if (alt.unreadCount > 0) {
                val unreadText = pluralStringResource(
                    FeatureWorldToolsR.plurals.alt_monitor_unread_count,
                    alt.unreadCount,
                    alt.unreadCount,
                )
                stringResource(ViewerResourceBridge.stringResByName("alt_monitor_status_with_unread", "%1\$s · %2\$s"), statusLabel, unreadText)
            } else {
                statusLabel
            }
            val dotColor = when (alt.connectionState) {
                ConnectionState.CONNECTED -> cs.secondary
                ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> cs.tertiary
                ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> cs.error
            }
            if (!look.chipsEnabled) {
                val stateTokens = rememberThemedControlStateTokens()
                val hairlineTokens = resolveHairlineChipTabTokens(
                    selected = isSelected,
                    enabled = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                val interactionSource = remember { MutableInteractionSource() }
                CompositionLocalProvider(LocalFocusRingShape provides hairlineTokens.shape) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minHeight = 52.dp)
                            .linkpointFocusRingIndicator(interactionSource, shape = hairlineTokens.shape)
                            .clip(hairlineTokens.shape)
                            .background(hairlineTokens.containerColor)
                            .hairlineChipTabUnderline(hairlineTokens)
                            .themedInteractiveState(
                                interactionSource = interactionSource,
                                enabled = true,
                                shape = hairlineTokens.shape,
                                pointerIcon = PointerIcon.Hand,
                                stateTokens = stateTokens,
                                drawBorder = false,
                            )
                            .audioSelectable(
                                selected = isSelected,
                                interactionSource = interactionSource,
                                indication = LocalIndication.current,
                                role = Role.Tab,
                                sound = UiInteractionSound.TAB_SWITCH,
                                hapticEffect = HapticEffect.SELECTION_TICK,
                                onClick = { onSelectAlt(alt.accountScope) },
                            )
                            .testTag("alt_monitor_tab_${alt.accountScope}"),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = density.listSpacing, vertical = density.compactSpacing),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(LocalLinkpointLook.current.badgeShape)
                                        .background(accentColor, LocalLinkpointLook.current.badgeShape),
                                )
                                Spacer(Modifier.width(density.microSpacing))
                                Text(
                                    text = resolvedProfile.residentName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = hairlineTokens.contentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(density.microSpacing))
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(LocalLinkpointLook.current.badgeShape)
                                        .background(dotColor),
                                )
                            }
                            if (roleBadge != null) {
                                Spacer(Modifier.height(2.dp))
                                AccountRoleBadgePill(
                                    label = roleBadge,
                                    accentColor = accentColor,
                                    surfaceColor = hairlineTokens.containerColor,
                                    modifier = Modifier.testTag("alt_monitor_role_badge_${alt.accountScope}"),
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = statusSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = hairlineTokens.contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                val chipContainerColor = if (isSelected) {
                    resolveAccountAccentContainerColor(accentColor, cs.surfaceContainer, alpha = 0.16f)
                } else {
                    cs.surfaceContainer
                }
                ThemedSurface(
                    onClick = { onSelectAlt(alt.accountScope) },
                    selected = isSelected,
                    containerColor = chipContainerColor,
                    borderColor = if (isSelected) accentColor else null,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 52.dp)
                        .clip(look.cardShape)
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                        }
                        .testTag("alt_monitor_tab_${alt.accountScope}"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = density.listSpacing, vertical = density.compactSpacing),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(LocalLinkpointLook.current.badgeShape)
                                    .background(accentColor, LocalLinkpointLook.current.badgeShape),
                            )
                            Spacer(Modifier.width(density.microSpacing))
                            Text(
                                text = resolvedProfile.residentName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) accentColor else contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(density.microSpacing))
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(look.badgeShape)
                                    .background(dotColor),
                            )
                        }
                        if (roleBadge != null) {
                            Spacer(Modifier.height(2.dp))
                            AccountRoleBadgePill(
                                label = roleBadge,
                                accentColor = accentColor,
                                surfaceColor = chipContainerColor,
                                modifier = Modifier.testTag("alt_monitor_role_badge_${alt.accountScope}"),
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = statusSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) accentColor else contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun altConnectionLabel(state: ConnectionState): String = when (state) {
    ConnectionState.CONNECTED -> stringResource(ViewerResourceBridge.stringResByName("alt_monitor_status_online", "Online"))
    ConnectionState.CONNECTING -> stringResource(FeatureWorldToolsR.string.alt_monitor_status_connecting)
    ConnectionState.RECONNECTING -> stringResource(FeatureWorldToolsR.string.alt_monitor_status_reconnecting)
    ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> stringResource(ViewerResourceBridge.stringResByName("alt_monitor_status_offline", "Offline"))
}

@Composable
private fun formatCompactTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return stringResource(FeatureWorldToolsR.string.alt_monitor_just_now)
    val elapsedMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    if (elapsedMs < 60_000L) return stringResource(FeatureWorldToolsR.string.alt_monitor_just_now)
    return LocaleFormatters.formatLocalizedShortTime(timestampMs)
}

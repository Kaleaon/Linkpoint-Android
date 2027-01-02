package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.autoAcceptFriendTp
import app.linkpoint.viewer.data.autoAwayOnBackground
import app.linkpoint.viewer.data.autoAwayTimeoutSeconds
import app.linkpoint.viewer.data.autoResponseEnabled
import app.linkpoint.viewer.data.autoResponseMessage
import app.linkpoint.viewer.data.autoResponseMutedEnabled
import app.linkpoint.viewer.data.autoResponseMutedMessage
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabled
import app.linkpoint.viewer.data.autoResponseNonFriendsMessage
import app.linkpoint.viewer.data.awayMessage
import app.linkpoint.viewer.data.busyAutoDeclineInventory
import app.linkpoint.viewer.data.busyAutoDeclineTp
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDecline
import app.linkpoint.viewer.data.busyMessage
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import app.linkpoint.viewer.data.vipFriendsSkipAutoReply
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.resetPresenceSettingsForActiveAccount
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccountScopeBanner
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Save-guarded Auto-Response & Auto-Away settings dialog (Away & Busy rules, inactivity auto-away,
 * and granular Online IM auto-responses). All controls commit atomically on Save, and unsaved edits
 * prompt for discard confirmation before dismissing.
 */
@Composable
fun PresenceSettingsDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    val syncAndroidDndToBusyState by host.syncAndroidDndToBusy.collectAsStateWithLifecycle()
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val (_, activeResidentName) = host.activeGridAndResident()
    var awayDraft by remember(presence.awayMessage) { mutableStateOf(presence.awayMessage) }
    var busyDraft by remember(presence.busyMessage) { mutableStateOf(presence.busyMessage) }
    var autoDeclineTp by remember(presence.busyAutoDeclineTp) { mutableStateOf(presence.busyAutoDeclineTp) }
    var autoAcceptFriendTp by remember(presence.autoAcceptFriendTp) { mutableStateOf(presence.autoAcceptFriendTp) }
    var busyExemptFriendsFromTpDecline by remember(presence.busyExemptFriendsFromTpDecline) {
        mutableStateOf(presence.busyExemptFriendsFromTpDecline)
    }
    var autoDeclineInventory by remember(presence.busyAutoDeclineInventory) {
        mutableStateOf(presence.busyAutoDeclineInventory)
    }
    var autoAwayTimeoutSeconds by remember(presence.autoAwayTimeoutSeconds) {
        mutableIntStateOf(presence.normalizedAutoAwayTimeoutSeconds())
    }
    var autoAwayOnBackground by remember(presence.autoAwayOnBackground) {
        mutableStateOf(presence.autoAwayOnBackground)
    }
    var syncAndroidDndToBusy by remember(syncAndroidDndToBusyState) {
        mutableStateOf(syncAndroidDndToBusyState)
    }
    var vipFriendsSkipAutoReply by remember(presence.vipFriendsSkipAutoReply) {
        mutableStateOf(presence.vipFriendsSkipAutoReply)
    }
    var autoResponseEnabled by remember(presence.autoResponseEnabled) {
        mutableStateOf(presence.autoResponseEnabled)
    }
    var autoResponseDraft by remember(presence.autoResponseMessage) {
        mutableStateOf(presence.autoResponseMessage)
    }
    var autoResponseNonFriendsEnabled by remember(presence.autoResponseNonFriendsEnabled) {
        mutableStateOf(presence.autoResponseNonFriendsEnabled)
    }
    var autoResponseNonFriendsDraft by remember(presence.autoResponseNonFriendsMessage) {
        mutableStateOf(presence.autoResponseNonFriendsMessage)
    }
    var autoResponseMutedEnabled by remember(presence.autoResponseMutedEnabled) {
        mutableStateOf(presence.autoResponseMutedEnabled)
    }
    var autoResponseMutedDraft by remember(presence.autoResponseMutedMessage) {
        mutableStateOf(presence.autoResponseMutedMessage)
    }
    val defaultAwayMessage = stringResource(ViewerResourceBridge.stringResByName("social_presence_default_away_message", "I am currently away from my device and will reply when I return."))
    val defaultBusyMessage = stringResource(ViewerResourceBridge.stringResByName("social_presence_default_busy_message", "I am in Busy mode right now and cannot respond to messages."))
    var awayBusyMessagesExpanded by remember {
        mutableStateOf(
            (
                presence.awayMessage != PresenceConfig.DEFAULT_AWAY_MESSAGE &&
                    presence.awayMessage != defaultAwayMessage
                ) ||
                (
                    presence.busyMessage != PresenceConfig.DEFAULT_BUSY_MESSAGE &&
                        presence.busyMessage != defaultBusyMessage
                    ),
        )
    }
    var showDiscardConfirm by remember { mutableStateOf(false) }

    val isDirty =
        awayDraft != presence.awayMessage ||
            busyDraft != presence.busyMessage ||
            autoDeclineTp != presence.busyAutoDeclineTp ||
            autoAcceptFriendTp != presence.autoAcceptFriendTp ||
            busyExemptFriendsFromTpDecline != presence.busyExemptFriendsFromTpDecline ||
            autoDeclineInventory != presence.busyAutoDeclineInventory ||
            autoAwayTimeoutSeconds != presence.normalizedAutoAwayTimeoutSeconds() ||
            autoAwayOnBackground != presence.autoAwayOnBackground ||
            syncAndroidDndToBusy != syncAndroidDndToBusyState ||
            vipFriendsSkipAutoReply != presence.vipFriendsSkipAutoReply ||
            autoResponseEnabled != presence.autoResponseEnabled ||
            autoResponseDraft != presence.autoResponseMessage ||
            autoResponseNonFriendsEnabled != presence.autoResponseNonFriendsEnabled ||
            autoResponseNonFriendsDraft != presence.autoResponseNonFriendsMessage ||
            autoResponseMutedEnabled != presence.autoResponseMutedEnabled ||
            autoResponseMutedDraft != presence.autoResponseMutedMessage

    val requestDismiss: () -> Unit = {
        if (isDirty) {
            showDiscardConfirm = true
        } else {
            onDismiss()
        }
    }

    ThemedDialog(
        title = stringResource(FeatureSocialR.string.social_presence_and_logs_presence_auto_response),
        onDismissRequest = onDismiss,
        canDismiss = !isDirty,
        onDismissBlocked = { showDiscardConfirm = true },
        archetype = AdaptiveDialogArchetype.STANDARD,
        modifier = Modifier.testTag("presence_settings_dialog"),
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = {
                    host.updatePresenceSettings(
                        awayMessage = awayDraft,
                        busyMessage = busyDraft,
                        busyAutoDeclineTp = autoDeclineTp,
                        busyAutoDeclineInventory = autoDeclineInventory,
                        autoAwayTimeoutSeconds = autoAwayTimeoutSeconds,
                        autoAwayOnBackground = autoAwayOnBackground,
                        autoResponseEnabled = autoResponseEnabled,
                        autoResponseMessage = autoResponseDraft,
                        autoResponseNonFriendsEnabled = autoResponseNonFriendsEnabled,
                        autoResponseNonFriendsMessage = autoResponseNonFriendsDraft,
                        autoResponseMutedEnabled = autoResponseMutedEnabled,
                        autoResponseMutedMessage = autoResponseMutedDraft,
                        autoAcceptFriendTp = autoAcceptFriendTp,
                        busyExemptFriendsFromTpDecline = busyExemptFriendsFromTpDecline,
                        syncAndroidDndToBusy = syncAndroidDndToBusy,
                        vipFriendsSkipAutoReply = vipFriendsSkipAutoReply,
                    )
                    onDismiss()
                },
                enabled = isDirty,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("presence_settings_save"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_save", "Save")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = requestDismiss,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("presence_settings_close"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_close", "Close")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val presenceBannerResident = activeResidentName.trim().ifBlank { "Resident" }
            val presenceBannerGrid = activeGrid.label.trim().ifBlank { "Second Life" }
            AccountScopeBanner(
                residentName = activeResidentName,
                gridLabel = activeGrid.label,
                onResetForAccount = { host.resetPresenceSettingsForActiveAccount() },
                modifier = Modifier.testTag("presence_account_scope_banner"),
                resetButtonTestTag = "presence_account_scope_reset",
                confirmResetTitle = stringResource(FeatureSocialR.string.social_presence_reset_confirm_title),
                confirmResetMessage = stringResource(
                    FeatureSocialR.string.social_presence_reset_confirm_message,
                    presenceBannerResident,
                    presenceBannerGrid,
                ),
            )
            ThemedSectionTitle(stringResource(FeatureSocialR.string.social_presence_away_busy_rules_section))
            Text(
                text = stringResource(FeatureSocialR.string.social_presence_and_logs_away_and_busy_trigger_simulator),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            val awayBusyToggleLabel = if (awayBusyMessagesExpanded) {
                stringResource(FeatureSocialR.string.social_presence_collapse_away_busy_messages)
            } else {
                stringResource(FeatureSocialR.string.social_presence_expand_away_busy_messages)
            }
            ThemedSurface(
                onClick = { awayBusyMessagesExpanded = !awayBusyMessagesExpanded },
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = contentCs.surfaceContainerLow,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(LocalLinkpointLook.current.tileShape)
                    .semantics {
                        role = Role.Button
                        onClick(label = awayBusyToggleLabel, action = null)
                    }
                    .linkpointExpandableState(
                        expanded = awayBusyMessagesExpanded,
                        expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")),
                        collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")),
                    )
                    .testTag("presence_away_busy_messages_toggle"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_presence_custom_away_busy_replies_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.onSurface,
                        )
                        if (!awayBusyMessagesExpanded) {
                            Text(
                                text = stringResource(FeatureSocialR.string.social_presence_custom_away_busy_replies_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(
                        imageVector = if (awayBusyMessagesExpanded) {
                            LinkpointIcons.Nav.ExpandLess
                        } else {
                            LinkpointIcons.Nav.ExpandMore
                        },
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            }
            if (awayBusyMessagesExpanded) {
                ThemedTextField(
                    value = awayDraft,
                    onValueChange = { awayDraft = it },
                    label = { Text(stringResource(FeatureSocialR.string.social_presence_and_logs_away_auto_reply)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_away_message_input"),
                )
                ThemedTextField(
                    value = busyDraft,
                    onValueChange = { busyDraft = it },
                    label = { Text(stringResource(FeatureSocialR.string.social_presence_and_logs_busy_auto_reply)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_busy_message_input"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_presence_busy_decline_tp_title),
                summary = stringResource(FeatureSocialR.string.social_presence_busy_decline_tp_summary),
                checked = autoDeclineTp,
                onCheckedChange = { autoDeclineTp = it },
                modifier = Modifier.testTag("presence_busy_decline_tp_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(ViewerResourceBridge.stringResByName("social_presence_auto_accept_friend_tp_title", "Auto-accept teleports from friends")),
                summary = stringResource(ViewerResourceBridge.stringResByName("social_presence_auto_accept_friend_tp_summary", "Automatically teleport when a friend sends a lure")),
                checked = autoAcceptFriendTp,
                onCheckedChange = { autoAcceptFriendTp = it },
                modifier = Modifier.testTag("presence_auto_accept_friend_tp_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(ViewerResourceBridge.stringResByName("social_presence_busy_exempt_friends_tp_title", "Exempt friends from Busy decline")),
                summary = stringResource(ViewerResourceBridge.stringResByName("social_presence_busy_exempt_friends_tp_summary", "Keep friend lures active while in Busy mode")),
                checked = busyExemptFriendsFromTpDecline,
                onCheckedChange = { busyExemptFriendsFromTpDecline = it },
                modifier = Modifier.testTag("presence_busy_exempt_friends_tp_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_presence_busy_decline_inventory_title),
                summary = stringResource(FeatureSocialR.string.social_presence_busy_decline_inventory_summary),
                checked = autoDeclineInventory,
                onCheckedChange = { autoDeclineInventory = it },
                modifier = Modifier.testTag("presence_busy_decline_inventory_switch"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(ViewerResourceBridge.stringResByName("social_presence_auto_away_section", "Auto-Away on Inactivity")))
            FlowRow(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                PresenceConfig.AUTO_AWAY_TIMEOUT_PRESETS_SECONDS.forEach { seconds ->
                    val label = if (seconds == 0) {
                        stringResource(ViewerResourceBridge.stringResByName("social_presence_auto_away_off", "Off"))
                    } else {
                        stringResource(ViewerResourceBridge.stringResByName("social_presence_auto_away_minutes", "%1\$dm"), seconds / 60)
                    }
                    ThemedChip(
                        label = label,
                        icon = LinkpointIcons.Status.PresenceAway,
                        selected = autoAwayTimeoutSeconds == seconds,
                        role = Role.RadioButton,
                        onClick = { autoAwayTimeoutSeconds = seconds },
                        modifier = Modifier.testTag("presence_auto_away_${seconds}s"),
                    )
                }
            }
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_presence_auto_away_background_title),
                summary = stringResource(FeatureSocialR.string.social_presence_auto_away_background_summary),
                checked = autoAwayOnBackground,
                onCheckedChange = { autoAwayOnBackground = it },
                modifier = Modifier.testTag("presence_auto_away_background_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_presence_sync_android_dnd_title),
                summary = stringResource(FeatureSocialR.string.social_presence_sync_android_dnd_summary),
                checked = syncAndroidDndToBusy,
                onCheckedChange = { syncAndroidDndToBusy = it },
                modifier = Modifier.testTag("presence_sync_android_dnd_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_presence_vip_skip_auto_reply_title),
                summary = stringResource(FeatureSocialR.string.social_presence_vip_skip_auto_reply_summary),
                checked = vipFriendsSkipAutoReply,
                onCheckedChange = { vipFriendsSkipAutoReply = it },
                modifier = Modifier.testTag("presence_vip_skip_auto_reply_switch"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(ViewerResourceBridge.stringResByName("social_presence_granular_auto_response_section", "Online IM Auto-Response")))
            ThemedSwitchRow(
                title = stringResource(ViewerResourceBridge.stringResByName("social_presence_standalone_auto_response_title", "Standalone Auto-Response")),
                summary = stringResource(FeatureSocialR.string.social_presence_standalone_auto_response_summary),
                checked = autoResponseEnabled,
                onCheckedChange = { autoResponseEnabled = it },
                modifier = Modifier.testTag("presence_auto_response_switch"),
            )
            if (autoResponseEnabled) {
                ThemedTextField(
                    value = autoResponseDraft,
                    onValueChange = { autoResponseDraft = it },
                    label = { Text(stringResource(FeatureSocialR.string.social_presence_standalone_auto_reply_label)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_auto_response_message_input"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_presence_non_friends_auto_response_title),
                summary = stringResource(FeatureSocialR.string.social_presence_non_friends_auto_response_summary),
                checked = autoResponseNonFriendsEnabled,
                onCheckedChange = { autoResponseNonFriendsEnabled = it },
                modifier = Modifier.testTag("presence_auto_response_non_friends_switch"),
            )
            if (autoResponseNonFriendsEnabled) {
                ThemedTextField(
                    value = autoResponseNonFriendsDraft,
                    onValueChange = { autoResponseNonFriendsDraft = it },
                    label = { Text(stringResource(FeatureSocialR.string.social_presence_non_friends_auto_reply_label)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_auto_response_non_friends_message_input"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_presence_muted_auto_response_title),
                summary = stringResource(FeatureSocialR.string.social_presence_muted_auto_response_summary),
                checked = autoResponseMutedEnabled,
                onCheckedChange = { autoResponseMutedEnabled = it },
                modifier = Modifier.testTag("presence_auto_response_muted_switch"),
            )
            if (autoResponseMutedEnabled) {
                ThemedTextField(
                    value = autoResponseMutedDraft,
                    onValueChange = { autoResponseMutedDraft = it },
                    label = { Text(stringResource(FeatureSocialR.string.social_presence_muted_auto_reply_label)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_auto_response_muted_message_input"),
                )
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSocialR.string.social_presence_discard_changes_title),
            message = stringResource(FeatureSocialR.string.social_presence_discard_changes_message),
            confirmLabel = stringResource(FeatureSocialR.string.social_presence_discard_changes_confirm),
            dismissLabel = stringResource(FeatureSocialR.string.social_presence_discard_changes_cancel),
            onConfirm = {
                showDiscardConfirm = false
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "presence_settings_discard_confirm",
            dismissTestTag = "presence_settings_discard_cancel",
        )
    }
}

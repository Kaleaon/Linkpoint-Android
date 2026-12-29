package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.CompanionStartResult
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ChatHistoryHydrator
import app.linkpoint.viewer.data.ChatLogExportRequest
import app.linkpoint.viewer.data.ChatLogNavigationTarget
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.ChatLogWindow
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.SavedAccountProfile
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
import app.linkpoint.viewer.data.biometricSavedAccountUnlockEnabled
import app.linkpoint.viewer.data.busyAutoDeclineInventory
import app.linkpoint.viewer.data.busyAutoDeclineTp
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDecline
import app.linkpoint.viewer.data.busyMessage
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.serverDmHistorySyncEnabled
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import app.linkpoint.viewer.data.vipFriendsSkipAutoReply
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID

private val chatLogTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

/** Returns the Material icon representing [PresenceStatus]. */
internal fun PresenceStatus.icon(): ImageVector = when (this) {
    PresenceStatus.ONLINE -> LinkpointIcons.Status.CheckCircle
    PresenceStatus.AWAY -> LinkpointIcons.Status.PresenceAway
    PresenceStatus.BUSY -> LinkpointIcons.Status.DoNotDisturb
}

/**
 * Compact, theme-faithful Presence indicator pill (Online / Away / Busy) for Chat and Top Bar.
 */
@Composable
fun PresenceStatusChip(
    host: ViewerHost,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    val onlineAutoResponseActive =
        presence.status == PresenceStatus.ONLINE && presence.hasActiveOnlineAutoResponse()
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val (container, content, border) = when (presence.status) {
        PresenceStatus.ONLINE -> Triple(
            cs.primaryContainer,
            cs.onPrimaryContainer,
            cs.primary,
        )

        PresenceStatus.AWAY -> Triple(
            cs.tertiaryContainer,
            cs.onTertiaryContainer,
            cs.tertiary,
        )

        PresenceStatus.BUSY -> Triple(
            cs.errorContainer,
            cs.onErrorContainer,
            cs.error,
        )
    }
    val statusLabel = presence.status.localizedLabel()
    val autoResponseActiveState = stringResource(R.string.social_presence_auto_response_active_state)
    val clickLabel = if (onlineAutoResponseActive) {
        stringResource(R.string.social_presence_status_chip_action_auto_response, statusLabel)
    } else {
        stringResource(R.string.social_presence_status_chip_action, statusLabel)
    }
    val interactiveModifier = modifier
        .defaultMinSize(minHeight = 48.dp)
        .clip(shape)
        .semantics {
            if (onlineAutoResponseActive) {
                stateDescription = autoResponseActiveState
            }
        }
        .audioClickable(
            role = Role.Button,
            onClickLabel = clickLabel,
            onClick = onClick,
        )
        .testTag("presence_status_chip")
    if (!look.chipsEnabled) {
        val editorialFg = ColorContrast.ensureMinContrast(border, cs.surface, look.textFloor)
        Row(
            modifier = interactiveModifier.padding(
                horizontal = LocalLinkpointDensity.current.menuItemVerticalPadding,
                vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = presence.status.icon(),
                contentDescription = null,
                tint = editorialFg,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = editorialFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onlineAutoResponseActive) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Reply,
                    contentDescription = null,
                    tint = editorialFg,
                    modifier = Modifier
                        .size(14.dp)
                        .testTag("presence_status_auto_response_badge"),
                )
            }
        }
        return
    }
    ThemedSurface(
        onClick = onClick,
        shape = shape,
        containerColor = container,
        border = look.borderStroke(color = border),
        useDefaultBorder = false,
        modifier =
        modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .semantics {
                role = Role.Button
                onClick(label = clickLabel, action = null)
                if (onlineAutoResponseActive) {
                    stateDescription = autoResponseActiveState
                }
            }
            .testTag("presence_status_chip"),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = presence.status.icon(),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onlineAutoResponseActive) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Reply,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier
                        .size(14.dp)
                        .testTag("presence_status_auto_response_badge"),
                )
            }
        }
    }
}

/**
 * Anchored quick status popover triggered by [PresenceStatusChip] for one-tap Online/Away/Busy
 * switching, live Standalone Auto-Response toggling, and navigating to [PresenceSettingsDialog].
 */
@Composable
fun PresenceQuickStatusMenu(
    host: ViewerHost,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        PresenceStatusChip(
            host = host,
            onClick = { menuExpanded = true },
        )
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.testTag("presence_quick_status_menu"),
        ) {
            Column(modifier = Modifier.selectableGroup()) {
                PresenceStatus.entries.forEach { st ->
                    val isSelected = presence.status == st
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                text = st.localizedLabel(),
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = st.icon(),
                                contentDescription = null,
                                tint = if (isSelected) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            host.setPresenceStatus(st)
                            menuExpanded = false
                        },
                        modifier = Modifier
                            .semantics {
                                role = Role.RadioButton
                                selected = isSelected
                            }
                            .testTag("presence_popover_status_${st.name.lowercase()}"),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.social_presence_standalone_auto_response_title)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Comms.Reply,
                        contentDescription = null,
                        tint = if (presence.autoResponseEnabled) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    ThemedSwitch(
                        checked = presence.autoResponseEnabled,
                        onCheckedChange = null,
                    )
                },
                onClick = {
                    host.setAutoResponseEnabled(!presence.autoResponseEnabled)
                },
                modifier = Modifier
                    .semantics {
                        role = Role.Switch
                        toggleableState = ToggleableState(presence.autoResponseEnabled)
                    }
                    .testTag("presence_popover_auto_response_toggle"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.social_presence_auto_response_settings)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Settings,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    menuExpanded = false
                    onOpenSettings()
                },
                modifier = Modifier
                    .semantics { role = Role.Button }
                    .testTag("presence_popover_open_settings"),
            )
        }
    }
}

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
    val cs = MaterialTheme.colorScheme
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
    val defaultAwayMessage = stringResource(R.string.social_presence_default_away_message)
    val defaultBusyMessage = stringResource(R.string.social_presence_default_busy_message)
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
        title = stringResource(R.string.social_presence_and_logs_presence_auto_response),
        onDismissRequest = onDismiss,
        canDismiss = !isDirty,
        onDismissBlocked = { showDiscardConfirm = true },
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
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
                Text(stringResource(R.string.social_info_save))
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
                Text(stringResource(R.string.social_info_close))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.social_presence_away_busy_rules_section))
            Text(
                text = stringResource(R.string.social_presence_and_logs_away_and_busy_trigger_simulator),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            val awayBusyToggleLabel = if (awayBusyMessagesExpanded) {
                stringResource(R.string.social_presence_collapse_away_busy_messages)
            } else {
                stringResource(R.string.social_presence_expand_away_busy_messages)
            }
            ThemedSurface(
                onClick = { awayBusyMessagesExpanded = !awayBusyMessagesExpanded },
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainerLow,
                useDefaultBorder = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .semantics {
                        role = Role.Button
                        onClick(label = awayBusyToggleLabel, action = null)
                    }
                    .linkpointExpandableState(
                        expanded = awayBusyMessagesExpanded,
                        expandedStateLabel = stringResource(R.string.a11y_state_expanded),
                        collapsedStateLabel = stringResource(R.string.a11y_state_collapsed),
                    )
                    .testTag("presence_away_busy_messages_toggle"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = LocalLinkpointDensity.current.screenPadding,
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.social_presence_custom_away_busy_replies_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurface,
                        )
                        if (!awayBusyMessagesExpanded) {
                            Text(
                                text = stringResource(R.string.social_presence_custom_away_busy_replies_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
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
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
            if (awayBusyMessagesExpanded) {
                ThemedTextField(
                    value = awayDraft,
                    onValueChange = { awayDraft = it },
                    label = { Text(stringResource(R.string.social_presence_and_logs_away_auto_reply)) },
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
                    label = { Text(stringResource(R.string.social_presence_and_logs_busy_auto_reply)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_busy_message_input"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_busy_decline_tp_title),
                summary = stringResource(R.string.social_presence_busy_decline_tp_summary),
                checked = autoDeclineTp,
                onCheckedChange = { autoDeclineTp = it },
                modifier = Modifier.testTag("presence_busy_decline_tp_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_auto_accept_friend_tp_title),
                summary = stringResource(R.string.social_presence_auto_accept_friend_tp_summary),
                checked = autoAcceptFriendTp,
                onCheckedChange = { autoAcceptFriendTp = it },
                modifier = Modifier.testTag("presence_auto_accept_friend_tp_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_busy_exempt_friends_tp_title),
                summary = stringResource(R.string.social_presence_busy_exempt_friends_tp_summary),
                checked = busyExemptFriendsFromTpDecline,
                onCheckedChange = { busyExemptFriendsFromTpDecline = it },
                modifier = Modifier.testTag("presence_busy_exempt_friends_tp_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_busy_decline_inventory_title),
                summary = stringResource(R.string.social_presence_busy_decline_inventory_summary),
                checked = autoDeclineInventory,
                onCheckedChange = { autoDeclineInventory = it },
                modifier = Modifier.testTag("presence_busy_decline_inventory_switch"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.social_presence_auto_away_section))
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
                        stringResource(R.string.social_presence_auto_away_off)
                    } else {
                        stringResource(R.string.social_presence_auto_away_minutes, seconds / 60)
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
                title = stringResource(R.string.social_presence_auto_away_background_title),
                summary = stringResource(R.string.social_presence_auto_away_background_summary),
                checked = autoAwayOnBackground,
                onCheckedChange = { autoAwayOnBackground = it },
                modifier = Modifier.testTag("presence_auto_away_background_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_sync_android_dnd_title),
                summary = stringResource(R.string.social_presence_sync_android_dnd_summary),
                checked = syncAndroidDndToBusy,
                onCheckedChange = { syncAndroidDndToBusy = it },
                modifier = Modifier.testTag("presence_sync_android_dnd_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_vip_skip_auto_reply_title),
                summary = stringResource(R.string.social_presence_vip_skip_auto_reply_summary),
                checked = vipFriendsSkipAutoReply,
                onCheckedChange = { vipFriendsSkipAutoReply = it },
                modifier = Modifier.testTag("presence_vip_skip_auto_reply_switch"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.social_presence_granular_auto_response_section))
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_standalone_auto_response_title),
                summary = stringResource(R.string.social_presence_standalone_auto_response_summary),
                checked = autoResponseEnabled,
                onCheckedChange = { autoResponseEnabled = it },
                modifier = Modifier.testTag("presence_auto_response_switch"),
            )
            if (autoResponseEnabled) {
                ThemedTextField(
                    value = autoResponseDraft,
                    onValueChange = { autoResponseDraft = it },
                    label = { Text(stringResource(R.string.social_presence_standalone_auto_reply_label)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_auto_response_message_input"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_non_friends_auto_response_title),
                summary = stringResource(R.string.social_presence_non_friends_auto_response_summary),
                checked = autoResponseNonFriendsEnabled,
                onCheckedChange = { autoResponseNonFriendsEnabled = it },
                modifier = Modifier.testTag("presence_auto_response_non_friends_switch"),
            )
            if (autoResponseNonFriendsEnabled) {
                ThemedTextField(
                    value = autoResponseNonFriendsDraft,
                    onValueChange = { autoResponseNonFriendsDraft = it },
                    label = { Text(stringResource(R.string.social_presence_non_friends_auto_reply_label)) },
                    maxLines = 3,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("presence_auto_response_non_friends_message_input"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(R.string.social_presence_muted_auto_response_title),
                summary = stringResource(R.string.social_presence_muted_auto_response_summary),
                checked = autoResponseMutedEnabled,
                onCheckedChange = { autoResponseMutedEnabled = it },
                modifier = Modifier.testTag("presence_auto_response_muted_switch"),
            )
            if (autoResponseMutedEnabled) {
                ThemedTextField(
                    value = autoResponseMutedDraft,
                    onValueChange = { autoResponseMutedDraft = it },
                    label = { Text(stringResource(R.string.social_presence_muted_auto_reply_label)) },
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
            title = stringResource(R.string.social_presence_discard_changes_title),
            message = stringResource(R.string.social_presence_discard_changes_message),
            confirmLabel = stringResource(R.string.social_presence_discard_changes_confirm),
            dismissLabel = stringResource(R.string.social_presence_discard_changes_cancel),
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

/**
 * Searchable, per-account app-private Chat & IM log history sheet with channel filters,
 * SAF plain-text export (`CreateDocument`), and Android Share sheet support.
 */
private enum class ChatLogTimeWindow(val durationMs: Long?) {
    ALL(null),
    LAST_HOUR(60L * 60L * 1000L),
    LAST_3_HOURS(3L * 60L * 60L * 1000L),
    LAST_24_HOURS(24L * 60L * 60L * 1000L),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatLogHistorySheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onOpenLocal: (() -> Unit)? = null,
    onOpenIm: ((peerId: UUID, peerName: String) -> Unit)? = null,
    onOpenGroup: ((groupId: UUID, groupName: String) -> Unit)? = null,
    initialChannelKey: String = ChatLogStore.CHANNEL_ALL,
    initialQuery: String = "",
    initialIcOnly: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val logsEnabled by host.chatLogsEnabled.collectAsStateWithLifecycle()
    val serverDmSyncEnabled by host.serverDmHistorySyncEnabled.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val selfId = host.session.selfId
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val activeGrid by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val openedAccount = remember(host) { host.captureChatLogAccountScope() }
    LaunchedEffect(connectionState, activeGrid, selfId) {
        if (openedAccount != host.captureChatLogAccountScope()) onDismiss()
    }
    // Never keep the previous account's transcript rendered after a context change.
    if (openedAccount != host.captureChatLogAccountScope()) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialDisplayLimit = remember(host.deviceTier) { host.defaultChatLogDisplayWindow() }
    var displayLimit by remember { mutableIntStateOf(initialDisplayLimit) }
    var window by remember {
        mutableStateOf(
            ChatLogWindow(
                records = emptyList(),
                totalStoredCount = 0,
                totalMatchingCount = 0,
                channels = listOf(ChatLogStore.CHANNEL_ALL to context.getString(R.string.social_logs_channel_all)),
                hasMore = false,
            ),
        )
    }
    var loading by remember { mutableStateOf(true) }
    var searchQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var debouncedQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var selectedChannel by remember(initialChannelKey) { mutableStateOf(initialChannelKey) }
    var icOnly by remember(initialIcOnly) { mutableStateOf(initialIcOnly) }
    var timeWindow by remember { mutableStateOf(ChatLogTimeWindow.ALL) }
    var filtered by remember { mutableStateOf<List<ChatLogRecord>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var reloadRevision by remember { mutableIntStateOf(0) }

    val channels = window.channels
    val allChannelsLabel = stringResource(R.string.social_logs_channel_all_channels)
    val allChannelChipLabel =
        stringResource(R.string.social_logs_channel_all_count, window.totalStoredCount)
    val authorYouLabel = stringResource(R.string.social_logs_author_you)
    val authorIncomingLabel = stringResource(R.string.social_logs_author_incoming)
    val authorOutgoingLabel = stringResource(R.string.social_logs_author_outgoing)
    val selectedChannelLabel =
        remember(channels, selectedChannel, allChannelsLabel) {
            if (selectedChannel == ChatLogStore.CHANNEL_ALL) {
                allChannelsLabel
            } else {
                channels.firstOrNull { it.first == selectedChannel }?.second ?: selectedChannel
            }
        }

    LaunchedEffect(searchQuery) {
        if (searchQuery == debouncedQuery) return@LaunchedEffect
        if (searchQuery.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(180L)
            debouncedQuery = searchQuery
        }
    }

    LaunchedEffect(debouncedQuery, selectedChannel, icOnly, timeWindow, displayLimit, reloadRevision) {
        loading = true
        val startTimestampMs = timeWindow.durationMs?.let { System.currentTimeMillis() - it }
        val loaded =
            host.loadChatLogWindow(
                query = debouncedQuery,
                channelKey = selectedChannel,
                limit = displayLimit,
                icOnly = icOnly,
                startTimestampMs = startTimestampMs,
                accountScope = openedAccount,
            )
        val refined =
            withContext(Dispatchers.Default) {
                ChatLogStore.filter(
                    records = loaded.records,
                    query = debouncedQuery,
                    channelKey = selectedChannel,
                    icOnly = icOnly,
                    startTimestampMs = startTimestampMs,
                )
            }
        window = loaded
        filtered = refined
        loading = false
    }

    fun captureExportRequest() = ChatLogExportRequest(
        account = openedAccount,
        query = searchQuery,
        channelKey = selectedChannel,
        channelLabel = selectedChannelLabel,
        icOnly = icOnly,
        startTimestampMs = timeWindow.durationMs?.let { System.currentTimeMillis() - it },
    )
    var pendingExport by remember { mutableStateOf<ChatLogExportRequest?>(null) }

    val exportLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/plain"),
        ) { uri ->
            val request = pendingExport
            pendingExport = null
            if (uri == null || request == null || request.account != host.captureChatLogAccountScope()) {
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                val result =
                    withContext(Dispatchers.IO) {
                        SafDocumentWriter.writeStream(
                            context = context,
                            uri = uri,
                            openErrorMessage = context.getString(R.string.social_logs_export_open_failed),
                        ) { out ->
                            host.exportChatLogsToStream(output = out, request = request)
                        }
                    }
                statusMessage =
                    result.fold(
                        onSuccess = { exportedCount ->
                            context.resources.getQuantityString(R.plurals.social_logs_status_saved_lines, exportedCount, exportedCount)
                        },
                        onFailure = {
                            context.getString(
                                R.string.social_logs_status_export_failed,
                                it.message ?: context.getString(R.string.social_logs_unknown_error),
                            )
                        },
                    )
            }
        }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = stringResource(R.string.social_presence_and_logs_chat_im_logs),
        compactHeightScrollAdaptive = true,
        modifier = Modifier.testTag("chat_log_history_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        ViewportBoundedSheetBody(
            modifier = Modifier.padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            maxHeight = 620.dp,
            horizontalPadding = LocalLinkpointDensity.current.sectionSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            header = {
                AdaptiveCompactEntityHeader(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    leading = {
                        Icon(LinkpointIcons.Nav.History, contentDescription = null, tint = cs.primary)
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.social_presence_and_logs_chat_im_logs),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text =
                            stringResource(
                                R.string.social_presence_and_logs_stored_lines,
                                openedAccount.accountLabel,
                                window.totalStoredCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailing = {
                        ThemedIconButton(
                            onClick = {
                                val request = captureExportRequest()
                                if (request.account != host.captureChatLogAccountScope()) {
                                    onDismiss()
                                    return@ThemedIconButton
                                }
                                pendingExport = request
                                val safeName =
                                    request.account.accountLabel
                                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                        .ifBlank { "linkpoint" }
                                val _ = exportLauncher.safeLaunch("linkpoint_chat_$safeName.txt") {
                                    pendingExport = null
                                    statusMessage = context.getString(R.string.picker_file_unavailable)
                                }
                            },
                            enabled = window.totalMatchingCount > 0,
                            modifier =
                            Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_logs_save_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Download, contentDescription = stringResource(R.string.social_logs_save_text_cd))
                        }
                        ThemedIconButton(
                            onClick = {
                                val request = captureExportRequest()
                                if (request.account != host.captureChatLogAccountScope()) {
                                    onDismiss()
                                    return@ThemedIconButton
                                }
                                scope.launch {
                                    val safeName =
                                        request.account.accountLabel
                                            .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                            .ifBlank { "linkpoint" }
                                    val shareResult =
                                        withContext(Dispatchers.IO) {
                                            runCatching {
                                                val sharedDir = prepareSharedChatExportDir(context.cacheDir)
                                                // Never overwrite an already granted URI with a later account/filter export.
                                                val shareFile = File.createTempFile("linkpoint_chat_${safeName.take(64)}_", ".txt", sharedDir)
                                                val exportedCount =
                                                    FileOutputStream(shareFile).use { out ->
                                                        host.exportChatLogsToStream(output = out, request = request)
                                                    }
                                                val uri =
                                                    FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.files",
                                                        shareFile,
                                                    )
                                                uri to exportedCount
                                            }
                                        }
                                    shareResult.fold(
                                        onSuccess = { (uri, _) ->
                                            if (request.account != host.captureChatLogAccountScope()) return@fold
                                            val chooser =
                                                buildChatLogShareIntent(
                                                    context = context,
                                                    uri = uri,
                                                    subject = context.getString(
                                                        R.string.social_logs_share_subject,
                                                        openedAccount.accountLabel,
                                                    ),
                                                )
                                            val _ =
                                                runCatching {
                                                    context.startActivity(chooser)
                                                }.onFailure { error ->
                                                    if (error is CancellationException) throw error
                                                    statusMessage = context.getString(R.string.shell_logs_share_unavailable)
                                                }
                                        },
                                        onFailure = {
                                            val errDetail = it.message?.takeIf { m -> m.isNotBlank() }
                                                ?: context.getString(R.string.shell_dest_unknown_error)
                                            statusMessage = context.getString(R.string.shell_logs_share_failed, errDetail)
                                        },
                                    )
                                }
                            },
                            enabled = window.totalMatchingCount > 0,
                            modifier =
                            Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_logs_share_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Share, contentDescription = stringResource(R.string.offline_hub_chat_export_share_cd))
                        }
                        ThemedIconButton(
                            onClick = { confirmClear = true },
                            enabled = window.totalStoredCount > 0,
                            modifier =
                            Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_logs_clear_button"),
                        ) {
                            Icon(LinkpointIcons.Action.DeleteOutline, contentDescription = stringResource(R.string.social_logs_clear_cd), tint = cs.error)
                        }
                    },
                )
            },
            body = { listModifier ->
                val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
                ResponsiveLazyColumn(
                    modifier = listModifier
                        .then(if (LocalCompactChromeUnifiedScroll.current) Modifier.heightIn(max = 620.dp) else Modifier)
                        .testTag("chat_logs_body_list"),
                    contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: parent ThemedBottomSheet already applies sheet padding
                ) {
                    item(key = "chat_logs_controls") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = headerExtraBottomSpace),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            ThemedSwitchRow(
                                title = stringResource(R.string.social_logs_record_title),
                                summary = stringResource(R.string.social_logs_record_summary),
                                checked = logsEnabled,
                                onCheckedChange = { host.setChatLogsEnabled(it) },
                                modifier = Modifier.testTag("chat_logs_enable_switch"),
                            )

                            ThemedSwitchRow(
                                title = stringResource(R.string.social_logs_sync_dm_title),
                                summary = stringResource(R.string.social_logs_sync_dm_summary),
                                checked = serverDmSyncEnabled,
                                onCheckedChange = { host.setServerDmHistorySyncEnabled(it) },
                                modifier = Modifier.testTag("server_dm_history_sync_switch"),
                            )

                            ThemedSwitchRow(
                                title = stringResource(R.string.social_logs_ic_only_title),
                                summary = stringResource(R.string.social_logs_ic_only_summary),
                                checked = icOnly,
                                onCheckedChange = {
                                    icOnly = it
                                    displayLimit = initialDisplayLimit
                                },
                                modifier = Modifier.testTag("chat_logs_ic_only_switch"),
                            )

                            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                                for (option in ChatLogTimeWindow.entries) {
                                    val labelRes = when (option) {
                                        ChatLogTimeWindow.ALL -> R.string.social_logs_range_all
                                        ChatLogTimeWindow.LAST_HOUR -> R.string.social_logs_range_1h
                                        ChatLogTimeWindow.LAST_3_HOURS -> R.string.social_logs_range_3h
                                        ChatLogTimeWindow.LAST_24_HOURS -> R.string.social_logs_range_24h
                                    }
                                    ThemedChip(
                                        label = stringResource(labelRes),
                                        selected = timeWindow == option,
                                        onClick = {
                                            timeWindow = option
                                            displayLimit = initialDisplayLimit
                                        },
                                        modifier = Modifier.testTag("chat_logs_range_${option.name.lowercase()}"),
                                    )
                                }
                            }

                            ThemedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = { Text(stringResource(R.string.social_presence_and_logs_search_transcripts)) },
                                placeholder = { Text(stringResource(R.string.social_presence_and_logs_filter_by_resident_channel_or)) },
                                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        ThemedIconButton(onClick = { searchQuery = "" }) {
                                            Icon(LinkpointIcons.Action.ClearInput, contentDescription = stringResource(R.string.social_logs_clear_search_cd))
                                        }
                                    }
                                },
                                singleLine = true,
                                modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .worldTextInputFocus(host.worldInput)
                                    .testTag("chat_logs_search_input"),
                            )

                            if (channels.size > 1) {
                                val partitionedChannels = partitionChatLogChannelIndices(
                                    channels = channels,
                                    selectedChannel = selectedChannel,
                                )
                                ThemedFlowActionRow(
                                    modifier = Modifier.selectableGroup(),
                                    horizontalSpacing = 6.dp,
                                ) {
                                    for (channelIndex in partitionedChannels.inline) {
                                        val (key, label) = channels[channelIndex]
                                        val chipLabel = if (key == ChatLogStore.CHANNEL_ALL) allChannelChipLabel else label
                                        ThemedChip(
                                            label = chipLabel,
                                            selected = selectedChannel == key,
                                            role = Role.Tab,
                                            onClick = {
                                                selectedChannel = key
                                                displayLimit = initialDisplayLimit
                                            },
                                            modifier = Modifier.testTag("chat_logs_filter_$key"),
                                        )
                                    }
                                    if (partitionedChannels.overflow.isNotEmpty()) {
                                        val overflowActions = partitionedChannels.overflow.map { channelIndex ->
                                            val (key, label) = channels[channelIndex]
                                            val chipLabel = if (key == ChatLogStore.CHANNEL_ALL) allChannelChipLabel else label
                                            OverflowMenuAction(
                                                label = chipLabel,
                                                testTag = "chat_logs_filter_overflow_$key",
                                                onClick = {
                                                    selectedChannel = key
                                                    displayLimit = initialDisplayLimit
                                                },
                                            )
                                        }
                                        ThemedOverflowActionMenu(
                                            actions = overflowActions,
                                            contentDescription = stringResource(
                                                R.string.chat_logs_channels_more_cd,
                                                overflowActions.size,
                                            ),
                                            triggerTestTag = "chat_logs_channels_overflow_button",
                                            menuTestTag = "chat_logs_channels_overflow_menu",
                                        )
                                    }
                                }
                            }

                            statusMessage?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                    modifier = Modifier.linkpointPoliteStatus(),
                                )
                            }

                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }

                    when {
                        loading -> {
                            item(key = "chat_logs_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LinkpointLoadingState(
                                        layout = LinkpointLoadingLayout.Block,
                                        label = stringResource(R.string.social_chat_logs_loading),
                                    )
                                }
                            }
                        }

                        filtered.isEmpty() -> {
                            item(key = "chat_logs_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text =
                                        if (window.totalStoredCount == 0) {
                                            stringResource(R.string.social_logs_no_saved_transcripts)
                                        } else {
                                            stringResource(R.string.social_logs_no_matching_entries)
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        else -> {
                            items(
                                items = filtered,
                                key = { "${it.timestampMs}_${it.channelKey}_${it.senderName}_${it.message.hashCode()}" },
                            ) { entry ->
                                val navTarget =
                                    remember(entry, selfId, knownNames, friends, groups) {
                                        ChatHistoryHydrator.resolveNavigationTarget(
                                            record = entry,
                                            selfId = selfId,
                                            knownNames = knownNames,
                                            friends = friends,
                                            groups = groups,
                                        )
                                    }
                                val canNavigate =
                                    when (navTarget) {
                                        is ChatLogNavigationTarget.Local -> onOpenLocal != null
                                        is ChatLogNavigationTarget.Im -> onOpenIm != null
                                        is ChatLogNavigationTarget.Group -> onOpenGroup != null
                                        null -> false
                                    }
                                val openLabel = stringResource(R.string.social_presence_and_logs_open_conversation)
                                ThemedCard(
                                    onClick = if (canNavigate) {
                                        {
                                            when (val target = navTarget) {
                                                is ChatLogNavigationTarget.Local -> onOpenLocal?.invoke()
                                                is ChatLogNavigationTarget.Im -> onOpenIm?.invoke(target.peerId, target.peerName)
                                                is ChatLogNavigationTarget.Group -> onOpenGroup?.invoke(target.groupId, target.groupName)
                                                null -> Unit
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .themedEnabledState(canNavigate)
                                        .clip(look.cardShape)
                                        .then(
                                            if (canNavigate) {
                                                Modifier.semantics {
                                                    onClick(label = openLabel, action = null)
                                                }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .testTag("chat_log_card_${entry.channelKey}"),
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                        ) {
                                            val authorshipPrefix = if (entry.outgoing) authorYouLabel else authorIncomingLabel
                                            Text(
                                                text = "$authorshipPrefix · ${entry.senderName}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (entry.outgoing) cs.primary else cs.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .semantics(
                                                        properties =
                                                        AccessibleControlsDefaults.buildStatusSemantics(
                                                            label = entry.senderName,
                                                            state = if (entry.outgoing) authorOutgoingLabel else authorIncomingLabel,
                                                        ),
                                                    ),
                                            )
                                            val entryTime =
                                                Instant.ofEpochMilli(entry.timestampMs)
                                                    .atZone(ZoneId.systemDefault())
                                                    .format(chatLogTimeFmt.withLocale(Locale.getDefault()))
                                            Text(
                                                text = "${entry.channelLabel} · $entryTime",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                softWrap = false,
                                            )
                                        }
                                        Text(
                                            text = entry.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurface,
                                        )
                                    }
                                }
                            }
                            if (window.hasMore) {
                                item(key = "chat_logs_load_more") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ThemedButton(
                                            onClick = { displayLimit += initialDisplayLimit },
                                            variant = ThemedButtonVariant.TEXT,
                                            modifier = Modifier.testTag("chat_logs_load_more_button"),
                                        ) {
                                            Text(
                                                pluralStringResource(
                                                    R.plurals.social_logs_load_older_entries,
                                                    window.totalMatchingCount - filtered.size,
                                                    window.totalMatchingCount - filtered.size,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    if (confirmClear) {
        ThemedDialog(
            title = stringResource(R.string.social_presence_and_logs_clear_chat_logs),
            onDismissRequest = { confirmClear = false },
            confirmButton = {
                ThemedButton(
                    colors =
                    ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                    ),
                    onClick = {
                        confirmClear = false
                        scope.launch {
                            if (openedAccount != host.captureChatLogAccountScope()) {
                                onDismiss()
                                return@launch
                            }
                            host.clearChatLogs(openedAccount)
                            displayLimit = initialDisplayLimit
                            window =
                                ChatLogWindow(
                                    records = emptyList(),
                                    totalStoredCount = 0,
                                    totalMatchingCount = 0,
                                    channels = listOf(ChatLogStore.CHANNEL_ALL to context.getString(R.string.social_logs_channel_all)),
                                    hasMore = false,
                                )
                            filtered = emptyList()
                            reloadRevision++
                            statusMessage = context.getString(R.string.shell_logs_cleared)
                        }
                    },
                ) { Text(stringResource(R.string.social_presence_and_logs_clear)) }
            },
            dismissButton = {
                ThemedButton(onClick = {
                    confirmClear = false
                }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.social_info_cancel)) }
            },
        ) {
            Text(
                stringResource(
                    R.string.social_presence_and_logs_delete_all_stored_local_chat,
                    openedAccount.accountLabel,
                ),
            )
        }
    }
}

/**
 * Multi-Account Alt Switcher + quick Presence status picker, accessible from the Top Bar
 * across all 8 Linkpoint layout packs so residents can change status or swap alts without
 * digging into Settings or More.
 */
@Composable
fun AltAccountSwitcherDialog(
    host: ViewerHost,
    onOpenPresenceSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accounts by host.savedAccounts.collectAsStateWithLifecycle()
    val companionAlts by host.companionAlts.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val maxCompanionSessions = remember(deviceTier) { host.companionSessionManager.maxCompanionSessions() }
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    val biometricUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activeGrid = host.prefs.gridKey
    val activeName = host.activeAccountLabel()
    val cs = MaterialTheme.colorScheme
    var pendingRemoveProfile by remember { mutableStateOf<Pair<SavedAccountProfile, String>?>(null) }
    var biometricSwitchError by remember { mutableStateOf<String?>(null) }

    fun runWithBiometricGate(
        profile: SavedAccountProfile,
        hasSavedPwd: Boolean,
        onGranted: () -> Unit,
    ) {
        biometricSwitchError = null
        val decision = BiometricGatePolicy.evaluateSavedAccountGate(
            enabled = biometricUnlockEnabled,
            hasSavedCredential = hasSavedPwd,
            capability = BiometricGate.capability(context),
        )
        when (decision) {
            GateDecision.AllowDirectly,
            is GateDecision.FallbackUnavailable,
            -> onGranted()

            GateDecision.RequirePrompt -> {
                BiometricGate.authenticate(
                    context = context,
                    title = context.getString(R.string.social_alt_switch_biometric_title),
                    subtitle = context.getString(
                        R.string.social_alt_switch_biometric_subtitle,
                        profile.residentName,
                    ),
                ) { authResult ->
                    when (authResult) {
                        BiometricAuthResult.Succeeded,
                        is BiometricAuthResult.NotAvailable,
                        -> onGranted()

                        BiometricAuthResult.Cancelled -> {
                            biometricSwitchError = context.getString(
                                R.string.social_alt_switch_biometric_cancelled,
                            )
                        }

                        is BiometricAuthResult.Failed -> {
                            biometricSwitchError = context.getString(
                                R.string.social_alt_switch_biometric_failed,
                                authResult.message,
                            )
                        }
                    }
                }
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.social_presence_and_logs_presence_switch_alt),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("alt_account_switcher_dialog"),
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.social_info_close))
            }
        },
    ) {
        LazyColumn(
            modifier =
            Modifier
                .fillMaxWidth()
                .adaptiveDialogListHeight(
                    columnScope = this,
                    unifiedScrollMaxHeight = 460.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            item(key = "alt_dialog_presence_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ThemedSectionTitle(stringResource(R.string.social_presence_status_section))
                    ThemedButton(
                        onClick = {
                            onDismiss()
                            onOpenPresenceSettings()
                        },
                        modifier = Modifier.testTag("alt_dialog_edit_autoreply"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.social_presence_and_logs_auto_reply))
                    }
                }
            }

            item(key = "alt_dialog_presence_chips") {
                FlowRow(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    PresenceStatus.entries.forEach { st ->
                        ThemedChip(
                            label = st.localizedLabel(),
                            icon = st.icon(),
                            selected = presence.status == st,
                            role = Role.RadioButton,
                            onClick = { host.setPresenceStatus(st) },
                            modifier = Modifier.testTag("alt_dialog_presence_${st.name.lowercase()}"),
                        )
                    }
                }
            }

            item(key = "alt_dialog_accounts_divider") {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            }

            item(key = "alt_dialog_accounts_title") {
                ThemedSectionTitle(stringResource(R.string.shell_login_saved_accounts))
            }

            biometricSwitchError?.let { errText ->
                item(key = "alt_dialog_biometric_error") {
                    Text(
                        text = errText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.error,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("alt_switch_biometric_error"),
                    )
                }
            }

            if (accounts.isEmpty()) {
                item(key = "alt_dialog_accounts_empty") {
                    Text(
                        text = stringResource(R.string.social_presence_and_logs_sign_in_with_remember_checked),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                items(
                    items = accounts,
                    key = { "${it.gridKey}|${it.residentName.lowercase()}" },
                ) { profile ->
                    val isActive =
                        profile.gridKey.equals(activeGrid, ignoreCase = true) &&
                            profile.residentName.equals(activeName, ignoreCase = true)
                    val accountScope = profile.normalizedIdentity()
                    val isMonitored = companionAlts.any { it.accountScope == accountScope }
                    val monitorDisabled =
                        !isMonitored && companionAlts.size >= maxCompanionSessions
                    val gridLabel = Grid.byKey(profile.gridKey, customGrids).label
                    val hasSavedPwd =
                        host.prefs
                            .hasSavedPassword(
                                profile.gridKey,
                                profile.residentName,
                            )
                    SavedAccountRow(
                        profile = profile,
                        gridLabel = gridLabel,
                        isActive = isActive,
                        isMonitored = isMonitored,
                        monitorDisabled = monitorDisabled,
                        hasSavedPassword = hasSavedPwd,
                        cardShape = MaterialTheme.shapes.medium,
                        onMonitor = {
                            if (isMonitored) {
                                onDismiss()
                                host.openAltMonitorSheet(accountScope)
                            } else {
                                runWithBiometricGate(profile = profile, hasSavedPwd = hasSavedPwd) {
                                    when (host.startCompanionAccount(profile)) {
                                        is CompanionStartResult.Started,
                                        is CompanionStartResult.AlreadyActive,
                                        -> {
                                            onDismiss()
                                            host.openAltMonitorSheet(accountScope)
                                        }

                                        is CompanionStartResult.LimitReached -> {
                                            biometricSwitchError = companionAltLimitMessage(
                                                context = context,
                                                limit = maxCompanionSessions,
                                            )
                                        }

                                        CompanionStartResult.MissingSavedPassword -> {
                                            biometricSwitchError = context.getString(
                                                R.string.social_alt_monitor_password_required,
                                            )
                                        }

                                        CompanionStartResult.TermsNotAccepted -> {
                                            biometricSwitchError = context.getString(
                                                R.string.social_alt_monitor_tos_required,
                                            )
                                        }

                                        CompanionStartResult.MatchesPrimaryAccount -> onDismiss()
                                    }
                                }
                            }
                        },
                        onSwitch = {
                            runWithBiometricGate(profile = profile, hasSavedPwd = hasSavedPwd) {
                                onDismiss()
                                host.switchToSavedAccount(profile)
                            }
                        },
                        onRemove = { pendingRemoveProfile = profile to gridLabel },
                    )
                }
            }
        }
    }

    pendingRemoveProfile?.let { (profile, gridLabel) ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.social_confirm_remove_account_title),
            message =
            stringResource(
                R.string.social_confirm_remove_account_message,
                profile.residentName,
                gridLabel,
            ),
            confirmLabel = stringResource(R.string.social_confirm_remove_account_action),
            onConfirm = {
                pendingRemoveProfile = null
                host.removeSavedAccount(profile)
            },
            onDismiss = { pendingRemoveProfile = null },
            confirmTestTag = "alt_remove_confirm",
        )
    }
}

@Composable
private fun SavedAccountRow(
    profile: SavedAccountProfile,
    gridLabel: String,
    isActive: Boolean,
    isMonitored: Boolean,
    monitorDisabled: Boolean,
    hasSavedPassword: Boolean,
    cardShape: androidx.compose.ui.graphics.Shape,
    onMonitor: () -> Unit,
    onSwitch: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = cardShape,
        containerColor = when {
            isActive -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
            isMonitored -> cs.themedSubtleContainerTint(ContainerTone.SECONDARY)
            else -> null
        },
        border = LocalLinkpointLook.current.borderStroke(
            color = when {
                isActive -> cs.primary
                isMonitored -> cs.secondary
                else -> cs.outlineVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.listSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.residentName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = if (isActive) {
                                stringResource(R.string.social_accounts_grid_active, gridLabel)
                            } else {
                                gridLabel
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isActive) cs.primary else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (hasSavedPassword) {
                            Icon(
                                imageVector = LinkpointIcons.System.AuthKey,
                                contentDescription = stringResource(R.string.social_accounts_saved_password_cd),
                                tint = cs.primary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
                ThemedIconButton(
                    onClick = onRemove,
                    modifier =
                    Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("alt_remove_${profile.gridKey}_${profile.residentName}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(R.string.social_accounts_remove_resident_cd, profile.residentName),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
            if (!isActive) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    ThemedEntityActionButton(
                        actionLabel = stringResource(
                            if (isMonitored) {
                                R.string.social_presence_and_logs_monitoring
                            } else {
                                R.string.social_presence_and_logs_monitor
                            },
                        ),
                        entityName = profile.residentName,
                        style = if (isMonitored) EntityActionButtonStyle.TONAL else EntityActionButtonStyle.OUTLINED,
                        icon = LinkpointIcons.Action.VisibilityOn,
                        enabled = !monitorDisabled,
                        onClick = onMonitor,
                        modifier = Modifier.testTag("alt_monitor_${profile.gridKey}_${profile.residentName}"),
                    )
                    ThemedEntityActionButton(
                        actionLabel = stringResource(R.string.social_presence_and_logs_switch),
                        entityName = profile.residentName,
                        style = EntityActionButtonStyle.TONAL,
                        icon = Icons.Filled.SwapHoriz,
                        onClick = onSwitch,
                        modifier = Modifier.testTag("alt_switch_${profile.gridKey}_${profile.residentName}"),
                    )
                }
            }
        }
    }
}

internal fun buildChatLogShareIntent(
    context: Context,
    uri: Uri,
    subject: String,
    chooserTitle: CharSequence? = null,
    addNewTaskFlag: Boolean = context !is Activity,
): Intent {
    val resolvedChooserTitle =
        chooserTitle ?: context.getString(R.string.social_logs_share_chooser_title)
    val shareIntent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, resolvedChooserTitle, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return Intent.createChooser(shareIntent, resolvedChooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (addNewTaskFlag) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

internal const val CHAT_LOG_CHANNELS_MAX_INLINE = 6

/**
 * Splits [ChatLogHistorySheet] channel entries into bounded inline chips (capped at [maxInline])
 * and overflow entries for [ThemedOverflowActionMenu], always keeping both
 * [ChatLogStore.CHANNEL_ALL] and [selectedChannel] visible inline when present.
 */
internal fun partitionChatLogChannelIndices(
    channels: List<Pair<String, String>>,
    selectedChannel: String,
    maxInline: Int = CHAT_LOG_CHANNELS_MAX_INLINE,
): PartitionedSwitcherIndices {
    val totalCount = channels.size
    if (totalCount <= 0) {
        return PartitionedSwitcherIndices(inline = emptyList(), overflow = emptyList())
    }
    val allIndices = (0 until totalCount).toList()
    if (maxInline <= 0 || totalCount <= maxInline) {
        return PartitionedSwitcherIndices(inline = allIndices, overflow = emptyList())
    }
    val allChannelIndex = channels.indexOfFirst { it.first == ChatLogStore.CHANNEL_ALL }.takeIf { it >= 0 }
    val selectedIndex = channels.indexOfFirst { it.first == selectedChannel }.takeIf { it >= 0 }
    val pinned = buildList {
        if (allChannelIndex != null) add(allChannelIndex)
        if (selectedIndex != null && selectedIndex != allChannelIndex) add(selectedIndex)
    }
    val inline = allIndices.take(maxInline).toMutableList()
    for (pinnedIdx in pinned) {
        if (pinnedIdx !in inline) {
            val replacePos = inline.indexOfLast { it !in pinned }
            if (replacePos >= 0) {
                inline[replacePos] = pinnedIdx
            }
        }
    }
    val inlineSet = inline.toSet()
    val overflow = allIndices.filterNot { it in inlineSet }
    return PartitionedSwitcherIndices(inline = inline, overflow = overflow)
}

/**
 * Ensures `cacheDir/shared` exists and sweeps expired FileProvider export files before writing a
 * new chat log share export.
 */
internal fun prepareSharedChatExportDir(
    cacheDir: File,
    nowMs: Long = System.currentTimeMillis(),
): File {
    val sharedDir = File(cacheDir, "shared").apply {
        val _ = mkdirs()
    }
    val _ = app.linkpoint.viewer.diagnostics.AutoBugReporter.sweepExpiredSharedExports(
        sharedDir = sharedDir,
        nowMs = nowMs,
    )
    return sharedDir
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Shared prompt dialog for single-target teleport offers and requests, allowing the resident
 * to customize the outgoing message (truncated to 254 UTF-8 bytes) and optionally adjust
 * incoming friend teleport policies inline.
 */
@Composable
fun TeleportMessageDialog(
    recipientName: String,
    mode: TeleportMessageMode,
    onConfirm: (message: String) -> Unit,
    onDismiss: () -> Unit,
    isFriend: Boolean = false,
    autoAcceptFriendTp: Boolean? = null,
    onAutoAcceptFriendTpChange: ((Boolean) -> Unit)? = null,
    busyExemptFriendsFromTpDecline: Boolean? = null,
    onBusyExemptFriendsFromTpDeclineChange: ((Boolean) -> Unit)? = null,
) {
    val defaultMessage = stringResource(mode.defaultMessageRes)
    var message by remember(recipientName, mode, defaultMessage) { mutableStateOf(defaultMessage) }
    val fallbackRecipient = stringResource(ViewerResourceBridge.stringResByName("social_people_resident_fallback", "Resident"))
    val resolvedRecipient = recipientName.ifBlank { fallbackRecipient }
    val titleRes = when (mode) {
        TeleportMessageMode.OFFER -> UiComponentsR.string.social_teleport_offer_dialog_title
        TeleportMessageMode.REQUEST -> UiComponentsR.string.social_teleport_request_dialog_title
    }
    val helperRes = when (mode) {
        TeleportMessageMode.OFFER -> UiComponentsR.string.social_teleport_dialog_offer_helper
        TeleportMessageMode.REQUEST -> UiComponentsR.string.social_teleport_dialog_request_helper
    }
    val confirmLabelRes = when (mode) {
        TeleportMessageMode.OFFER -> UiComponentsR.string.social_teleport_dialog_send_offer
        TeleportMessageMode.REQUEST -> UiComponentsR.string.social_teleport_dialog_send_request
    }
    val recipientLine = if (isFriend) {
        stringResource(ViewerResourceBridge.stringResByName("social_teleport_dialog_recipient_friend", "To: %1\$s (Friend)"), resolvedRecipient)
    } else {
        stringResource(UiComponentsR.string.social_teleport_dialog_recipient, resolvedRecipient)
    }
    val showFriendPolicyCard = autoAcceptFriendTp != null &&
        onAutoAcceptFriendTpChange != null &&
        busyExemptFriendsFromTpDecline != null &&
        onBusyExemptFriendsFromTpDeclineChange != null

    ThemedDialog(
        title = stringResource(titleRes),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("teleport_message_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = {
                    val resolved = truncateTeleportMessageUtf8(message.trim())
                        .ifBlank { defaultMessage }
                    onConfirm(resolved)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("teleport_message_confirm_btn"),
            ) {
                Text(stringResource(confirmLabelRes))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("teleport_message_cancel_btn"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = recipientLine,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("teleport_message_recipient"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                ThemedTextField(
                    value = message,
                    onValueChange = { message = truncateTeleportMessageUtf8(it) },
                    label = { Text(stringResource(UiComponentsR.string.social_contact_sets_teleport_message_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("teleport_message_input"),
                )
                Text(
                    text = stringResource(helperRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("teleport_message_helper"),
                )
            }
            if (showFriendPolicyCard) {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("teleport_message_friend_policy_card"),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                        Text(
                            text = stringResource(UiComponentsR.string.social_teleport_dialog_friend_policy_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = contentCs.onSurface,
                        )
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("social_presence_auto_accept_friend_tp_title", "Auto-accept teleports from friends")),
                            summary = stringResource(ViewerResourceBridge.stringResByName("social_presence_auto_accept_friend_tp_summary", "Automatically teleport when a friend sends a lure")),
                            checked = autoAcceptFriendTp,
                            onCheckedChange = onAutoAcceptFriendTpChange,
                            modifier = Modifier.testTag("teleport_dialog_auto_accept_friend_tp_switch"),
                        )
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("social_presence_busy_exempt_friends_tp_title", "Exempt friends from Busy decline")),
                            summary = stringResource(ViewerResourceBridge.stringResByName("social_presence_busy_exempt_friends_tp_summary", "Keep friend lures active while in Busy mode")),
                            checked = busyExemptFriendsFromTpDecline,
                            onCheckedChange = onBusyExemptFriendsFromTpDeclineChange,
                            modifier = Modifier.testTag("teleport_dialog_busy_exempt_friends_tp_switch"),
                        )
                    }
                }
            }
        }
    }
}

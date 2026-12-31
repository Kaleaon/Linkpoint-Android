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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.net.truncateUtf8Bytes
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Confirmation prompt before sending rate-limited batch teleport offers to online friends,
 * with an opt-in (default OFF) offline SLURL IM fallback toggle for skipped offline members.
 */
@Composable
fun BatchTeleportConfirmDialog(
    setName: String,
    recipients: List<Friend>,
    resolveDisplayName: (Friend) -> String,
    onConfirm: (message: String, sendOfflineSlurl: Boolean) -> Unit,
    onDismiss: () -> Unit,
    offlineRecipients: List<Friend> = emptyList(),
    hostSlurl: String = "",
) {
    val defaultMessage = stringResource(ViewerResourceBridge.stringResByName("social_teleport_default_offer_message", "Join me"))
    var message by remember(setName, defaultMessage) { mutableStateOf(defaultMessage) }
    var sendOfflineSlurl by remember(setName, offlineRecipients) { mutableStateOf(false) }
    val previewNames = remember(recipients) {
        val shown = recipients.take(5).map { resolveDisplayName(it) }
        val extra = recipients.size - shown.size
        if (extra > 0) "${shown.joinToString(", ")} +$extra" else shown.joinToString(", ")
    }
    val canOfferOfflineSlurl = offlineRecipients.isNotEmpty() && hostSlurl.isNotBlank()
    val canConfirm = recipients.isNotEmpty() || (sendOfflineSlurl && canOfferOfflineSlurl)
    ThemedDialog(
        title = stringResource(UiComponentsR.string.social_contact_sets_teleport_confirm_title, setName),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(message, sendOfflineSlurl && canOfferOfflineSlurl) },
                enabled = canConfirm,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("contact_set_batch_tp_confirm_btn"),
            ) {
                Text(stringResource(UiComponentsR.string.social_contact_sets_teleport_send))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            if (recipients.isNotEmpty()) {
                Text(
                    text = pluralStringResource(
                        UiComponentsR.plurals.social_contact_sets_teleport_confirm_body,
                        recipients.size,
                        recipients.size,
                        setName,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else if (offlineRecipients.isNotEmpty()) {
                Text(
                    text = pluralStringResource(
                        UiComponentsR.plurals.social_batch_teleport_offline_only_body,
                        offlineRecipients.size,
                        offlineRecipients.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (previewNames.isNotBlank()) {
                Text(
                    text = previewNames,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ThemedTextField(
                value = message,
                onValueChange = { message = truncateUtf8Bytes(it, 254) },
                label = { Text(stringResource(UiComponentsR.string.social_contact_sets_teleport_message_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("contact_set_batch_tp_message_input"),
            )
            if (offlineRecipients.isNotEmpty()) {
                ThemedSwitchRow(
                    title = pluralStringResource(
                        UiComponentsR.plurals.social_batch_teleport_offline_skipped_toggle,
                        offlineRecipients.size,
                        offlineRecipients.size,
                    ),
                    summary = stringResource(UiComponentsR.string.social_batch_teleport_offline_slurl_hint),
                    checked = sendOfflineSlurl,
                    enabled = canOfferOfflineSlurl,
                    onCheckedChange = { sendOfflineSlurl = it },
                    modifier = Modifier.testTag("contact_set_batch_tp_offline_slurl_toggle"),
                )
            }
        }
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog

@Composable
internal fun ExternalTeleportConfirmDialog(host: ViewerHost) {
    val pending by host.pendingTeleportPrompt.collectAsStateWithLifecycle()
    val dest = pending ?: return
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val canTeleportLocation = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canTeleportLocation()
    }
    val canTeleport = PlacesUiLogic.canExecuteLocationTeleport(
        connectionState = sessionState,
        rlvaEnabled = rlvaEnabled,
        canTeleportLocation = canTeleportLocation,
    )
    var savedToRecent by remember(dest) { mutableStateOf(false) }

    ThemedDialog(
        title = stringResource(R.string.shell_root_teleport_to_slurl),
        subtitle =
        dest.gridHost?.let {
            stringResource(R.string.shell_root_external_link_host, it)
        } ?: stringResource(R.string.shell_root_external_link),
        accentColor = cs.primary,
        onDismissRequest = host::dismissPendingTeleport,
        modifier = Modifier.testTag("external_teleport_confirm_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissPendingTeleport,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("external_teleport_cancel"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmPendingTeleport,
                enabled = canTeleport,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("external_teleport_confirm"),
            ) {
                Text(stringResource(R.string.shell_root_teleport))
            }
        },
    ) {
        Text(
            text = dest.toDisplayLabel(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
        )
        if (!dest.gridHost.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.shell_root_grid_host, dest.gridHost.orEmpty()),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(R.string.shell_root_an_external_link_requested_an),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (!isConnected) {
            Text(
                text = stringResource(R.string.shell_root_teleport_blocked_disconnected),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                modifier = Modifier.testTag("external_teleport_blocked_reason"),
            )
        } else if (!canTeleportLocation) {
            Text(
                text = stringResource(R.string.shell_root_teleport_blocked_rlva),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                modifier = Modifier.testTag("external_teleport_blocked_reason"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = {
                    host.dismissPendingTeleport()
                    host.openLocationOnMap(dest)
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("external_teleport_open_map"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(
                    text = stringResource(R.string.shell_root_teleport_open_map),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = {
                    host.saveLandmarkDestination(dest)
                    savedToRecent = true
                },
                enabled = !savedToRecent,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("external_teleport_save_recent"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(
                    text = stringResource(
                        if (savedToRecent) {
                            R.string.shell_root_teleport_saved_recent
                        } else {
                            R.string.shell_root_teleport_save_recent
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

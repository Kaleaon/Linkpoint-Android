package app.linkpoint.viewer.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost

/**
 * Root-level self-update UI: runs the throttled automatic check once per
 * composition (i.e. per launch) and pops the update dialog whenever
 * [UpdateController] reports one. All colours, shapes, and type come from
 * the active Linkpoint theme — nothing is hardcoded here.
 */
@Composable
fun UpdateGate(host: ViewerHost) {
    val controller = host.updates
    val state by controller.state.collectAsState()

    LaunchedEffect(Unit) { controller.checkAuto() }

    when (val s = state) {
        is UpdateUiState.Available -> AlertDialog(
            onDismissRequest = { controller.dismiss() },
            title = { Text("Update available") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Linkpoint ${s.release.tag} is ready to install.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val name = s.release.name
                    if (!name.isNullOrBlank() && name != s.release.tag) {
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        "You're on v${s.currentVersionName}. The new build downloads from " +
                            "the project's GitHub releases and installs over this one — " +
                            "your settings are kept.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { controller.downloadAndInstall(s.release) },
                    modifier = Modifier.testTag("update_now_button"),
                ) { Text("Update now") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = { controller.skip(s.release) },
                        modifier = Modifier.testTag("update_skip_button"),
                    ) { Text("Skip this version") }
                    TextButton(
                        onClick = { controller.dismiss() },
                        modifier = Modifier.testTag("update_later_button"),
                    ) { Text("Later") }
                }
            },
            modifier = Modifier.testTag("update_available_dialog"),
        )

        is UpdateUiState.Downloading -> AlertDialog(
            onDismissRequest = { /* a download in flight is not dismissible */ },
            title = { Text("Downloading update") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.total > 0) {
                        LinearProgressIndicator(
                            progress = { s.fraction },
                            modifier = Modifier.fillMaxWidth().testTag("update_progress"),
                        )
                        Text(
                            "${s.percent}% of Linkpoint ${s.release.tag}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            "Downloading Linkpoint ${s.release.tag}…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = {}, enabled = false) { Text("Please wait") }
            },
            modifier = Modifier.testTag("update_downloading_dialog"),
        )

        is UpdateUiState.NeedsInstallPermission -> AlertDialog(
            onDismissRequest = { controller.dismiss() },
            title = { Text("Allow Linkpoint to install updates") },
            text = {
                Text(
                    "The update is downloaded, but Android needs your OK before Linkpoint " +
                        "can install it. Open Settings, turn on \"Allow from this source\" " +
                        "for Linkpoint, then come back here and tap Install.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = { controller.openInstallSettings() },
                    modifier = Modifier.testTag("update_open_settings_button"),
                ) { Text("Open Settings") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = { controller.retryInstall() },
                        modifier = Modifier.testTag("update_install_button"),
                    ) { Text("Install") }
                    TextButton(
                        onClick = { controller.dismiss() },
                        modifier = Modifier.testTag("update_permission_later_button"),
                    ) { Text("Later") }
                }
            },
            modifier = Modifier.testTag("update_permission_dialog"),
        )

        is UpdateUiState.Failed -> AlertDialog(
            onDismissRequest = { controller.dismiss() },
            title = { Text("Update failed") },
            text = {
                Text(
                    s.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            },
            confirmButton = {
                Button(
                    onClick = { controller.retry() },
                    modifier = Modifier.testTag("update_retry_button"),
                ) { Text("Retry") }
            },
            dismissButton = {
                TextButton(
                    onClick = { controller.dismiss() },
                    modifier = Modifier.testTag("update_dismiss_button"),
                ) { Text("Dismiss") }
            },
            modifier = Modifier.testTag("update_failed_dialog"),
        )

        else -> Unit // Idle / Checking / UpToDate: no popup; Settings shows inline status.
    }
}

/**
 * Settings-row controls for the manual path: a "Check for updates" button
 * (ignores the auto-check throttle) plus the inline up-to-date / checking
 * line. An available update surfaces through [UpdateGate]'s popup.
 */
@Composable
fun UpdateSettingsRow(host: ViewerHost) {
    val controller = host.updates
    val state by controller.state.collectAsState()
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedButton(
            onClick = { controller.checkManual() },
            enabled = state !is UpdateUiState.Checking && state !is UpdateUiState.Downloading,
            modifier = Modifier.testTag("settings_check_updates"),
        ) { Text("Check for updates") }
        when (val s = state) {
            is UpdateUiState.Checking -> Text(
                "Checking for updates…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            is UpdateUiState.UpToDate -> Text(
                "You're on the latest version — v${s.versionName}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("settings_up_to_date"),
            )
            else -> Unit
        }
    }
}

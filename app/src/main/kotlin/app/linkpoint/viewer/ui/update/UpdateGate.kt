package app.linkpoint.viewer.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.asString
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.update.UpdateController
import app.linkpoint.viewer.update.UpdateUiState
import app.linkpoint.viewer.host.R as ViewerHostR

/**
 * Root-level self-update UI: runs the throttled automatic check once per
 * composition (i.e. per launch) and pops the update dialog whenever
 * [UpdateController] reports one. All colours, shapes, and type come from
 * the active Linkpoint theme — nothing is hardcoded here.
 */
@Composable
fun UpdateGate(host: ViewerHost) {
    UpdateGate(controller = host.updates)
}

@Composable
internal fun UpdateGate(
    controller: UpdateController,
    runAutoCheck: Boolean = true,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val densityTokens = LocalLinkpointLook.current.densityTokens

    if (runAutoCheck) {
        LaunchedEffect(Unit) { controller.checkAuto() }
    }

    when (val s = state) {
        is UpdateUiState.Available -> ThemedAlertDialog(
            onDismissRequest = { controller.dismiss() },
            title = { Text(stringResource(R.string.shell_update_available_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing)) {
                    Text(
                        stringResource(R.string.shell_update_ready_to_install, s.release.tag),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val name = s.release.name
                    if (!name.isNullOrBlank() && name != s.release.tag) {
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        stringResource(R.string.shell_update_available_body, s.currentVersionName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = { controller.downloadAndInstall(s.release) },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier.testTag("update_now_button"),
                ) { Text(stringResource(R.string.shell_update_now)) }
            },
            dismissButton = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    ThemedButton(
                        onClick = { controller.skip(s.release) },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("update_skip_button"),
                    ) { Text(stringResource(R.string.shell_update_skip_version)) }
                    ThemedButton(
                        onClick = { controller.dismiss() },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("update_later_button"),
                    ) { Text(stringResource(R.string.shell_update_later)) }
                }
            },
            modifier = Modifier.testTag("update_available_dialog"),
        )

        is UpdateUiState.Downloading -> ThemedAlertDialog(
            onDismissRequest = { /* a download in flight is not dismissible */ },
            canDismiss = false,
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
            title = { Text(stringResource(R.string.shell_update_downloading_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                    if (s.total > 0) {
                        ThemedLinearProgressIndicator(
                            progress = { s.fraction },
                            modifier = Modifier.fillMaxWidth().testTag("update_progress"),
                        )
                        Text(
                            stringResource(R.string.shell_update_downloading_progress, s.percent, s.release.tag),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        ThemedLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.shell_update_downloading_indeterminate, s.release.tag),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                ThemedButton(
                    onClick = { controller.cancelDownload() },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.testTag("update_cancel_download_button"),
                ) { Text(stringResource(R.string.shell_update_cancel_download)) }
            },
            modifier = Modifier.testTag("update_downloading_dialog"),
        )

        is UpdateUiState.ReadyToInstall -> ThemedAlertDialog(
            onDismissRequest = { controller.dismiss() },
            title = { Text(stringResource(ViewerHostR.string.shell_update_ready_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing)) {
                    Text(
                        stringResource(R.string.shell_update_ready_to_install, s.release.tag),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val name = s.release.name
                    if (!name.isNullOrBlank() && name != s.release.tag) {
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        stringResource(R.string.shell_update_ready_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = { controller.installReady() },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier.testTag("update_ready_install_button"),
                ) { Text(stringResource(R.string.shell_update_install)) }
            },
            dismissButton = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    ThemedButton(
                        onClick = { controller.skip(s.release) },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("update_ready_skip_button"),
                    ) { Text(stringResource(R.string.shell_update_skip_version)) }
                    ThemedButton(
                        onClick = { controller.dismiss() },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("update_ready_later_button"),
                    ) { Text(stringResource(R.string.shell_update_later)) }
                }
            },
            modifier = Modifier.testTag("update_ready_dialog"),
        )

        is UpdateUiState.NeedsInstallPermission -> ThemedAlertDialog(
            onDismissRequest = { controller.dismiss() },
            title = { Text(stringResource(R.string.shell_update_permission_title)) },
            text = {
                Text(
                    stringResource(R.string.shell_update_permission_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                ThemedButton(
                    onClick = { controller.openInstallSettings() },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier.testTag("update_open_settings_button"),
                ) { Text(stringResource(R.string.shell_update_open_settings)) }
            },
            dismissButton = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    ThemedButton(
                        onClick = { controller.retryInstall() },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("update_install_button"),
                    ) { Text(stringResource(R.string.shell_update_install)) }
                    ThemedButton(
                        onClick = { controller.dismiss() },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("update_permission_later_button"),
                    ) { Text(stringResource(R.string.shell_update_later)) }
                }
            },
            modifier = Modifier.testTag("update_permission_dialog"),
        )

        is UpdateUiState.Failed -> ThemedAlertDialog(
            onDismissRequest = { controller.dismiss() },
            title = { Text(stringResource(R.string.shell_update_failed_title)) },
            text = {
                Text(
                    s.message.asString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            },
            confirmButton = {
                ThemedButton(
                    onClick = { controller.retry() },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier.testTag("update_retry_button"),
                ) { Text(stringResource(R.string.shell_update_retry)) }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { controller.dismiss() },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.testTag("update_dismiss_button"),
                ) { Text(stringResource(R.string.shell_update_dismiss)) }
            },
            modifier = Modifier.testTag("update_failed_dialog"),
        )

        else -> Unit // Idle / Checking / UpToDate: no popup; Settings shows inline status.
    }
}

/** Which login-surface update status row (if any) a state earns. */
internal enum class LoginUpdateRowKind { NONE, READY, DEFERRED, DOWNLOADING, PERMISSION }

/**
 * Pure row-visibility mapping: only a staged/downloaded update earns a row.
 * Available (not yet downloaded) and Failed stay dialog-only, so the login
 * screen never claims an update that is not on disk and never blocks login.
 */
internal fun loginUpdateRowKind(state: UpdateUiState, deferredTag: String?): LoginUpdateRowKind = when (state) {
    is UpdateUiState.ReadyToInstall -> LoginUpdateRowKind.READY

    is UpdateUiState.Downloading -> LoginUpdateRowKind.DOWNLOADING

    is UpdateUiState.NeedsInstallPermission -> LoginUpdateRowKind.PERMISSION

    is UpdateUiState.Idle ->
        if (deferredTag != null) LoginUpdateRowKind.DEFERRED else LoginUpdateRowKind.NONE

    else -> LoginUpdateRowKind.NONE
}

/**
 * Non-blocking update status row under the login form. A deferred verified
 * APK (after "Later" or process death) stays one tap from installing —
 * the tap restores with signer re-verify — without re-popping the dialog.
 * Buttons are ordinary focusable themed controls, so D-pad reaches them.
 */
@Composable
fun LoginUpdateStatusRow(host: ViewerHost) {
    LoginUpdateStatusRow(controller = host.updates)
}

@Composable
internal fun LoginUpdateStatusRow(controller: UpdateController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val deferredTag = remember(state) { controller.deferredInstallTag() }
    val kind = loginUpdateRowKind(state, deferredTag)
    if (kind == LoginUpdateRowKind.NONE) return
    val densityTokens = LocalLinkpointLook.current.densityTokens
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = densityTokens.listSpacing)
            .testTag("login_update_row"),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = when (val s = state) {
                is UpdateUiState.ReadyToInstall ->
                    stringResource(R.string.shell_update_ready_to_install, s.release.tag)

                is UpdateUiState.Downloading ->
                    if (s.total > 0) {
                        stringResource(R.string.shell_update_downloading_progress, s.percent, s.release.tag)
                    } else {
                        stringResource(R.string.shell_update_downloading_indeterminate, s.release.tag)
                    }

                is UpdateUiState.NeedsInstallPermission ->
                    stringResource(R.string.shell_update_permission_title)

                else ->
                    stringResource(R.string.shell_update_ready_to_install, deferredTag.orEmpty())
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (kind) {
            LoginUpdateRowKind.READY -> ThemedButton(
                onClick = { controller.installReady() },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.testTag("login_update_install_button"),
            ) { Text(stringResource(R.string.shell_update_install)) }

            LoginUpdateRowKind.DEFERRED -> ThemedButton(
                onClick = { controller.installDeferred() },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.testTag("login_update_install_button"),
            ) { Text(stringResource(R.string.shell_update_install)) }

            LoginUpdateRowKind.DOWNLOADING -> ThemedButton(
                onClick = { controller.cancelDownload() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.testTag("login_update_cancel_button"),
            ) { Text(stringResource(R.string.shell_update_cancel_download)) }

            LoginUpdateRowKind.PERMISSION -> ThemedButton(
                onClick = { controller.openInstallSettings() },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.testTag("login_update_settings_button"),
            ) { Text(stringResource(R.string.shell_update_open_settings)) }

            LoginUpdateRowKind.NONE -> Unit
        }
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
    val state by controller.state.collectAsStateWithLifecycle()
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
    ) {
        ThemedButton(
            onClick = { controller.checkManual() },
            variant = ThemedButtonVariant.OUTLINED,
            enabled = state !is UpdateUiState.Checking && state !is UpdateUiState.Downloading,
            modifier = Modifier.testTag("settings_check_updates"),
        ) { Text(stringResource(R.string.shell_update_check_for_updates)) }
        when (val s = state) {
            is UpdateUiState.Checking -> Text(
                stringResource(R.string.shell_update_checking),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            is UpdateUiState.UpToDate -> Text(
                stringResource(R.string.shell_update_up_to_date, s.versionName),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("settings_up_to_date"),
            )

            else -> Unit
        }
    }
}

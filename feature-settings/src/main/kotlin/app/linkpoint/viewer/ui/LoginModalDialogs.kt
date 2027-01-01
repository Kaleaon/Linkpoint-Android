package app.linkpoint.viewer.ui

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.ProbedGridInfo
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun LoginModalDialogs(
    host: ViewerHost,
    pendingCrash: BugReport?,
    working: Boolean,
    startupOverlay: StartupOverlay,
    showAppearance: Boolean,
    onDismissAppearance: () -> Unit,
    showLanguagePicker: Boolean,
    onDismissLanguagePicker: () -> Unit,
    showAddGridDialog: Boolean,
    scannedCustomGridUri: String,
    scannedCustomGridLabel: String,
    scannedCustomGridTlsFingerprint: String? = null,
    onApplyScannedInviteCode: (String) -> Unit,
    onDismissAddGrid: () -> Unit,
    onAddGrid: suspend (String, String) -> Unit,
    onAddGridWithTransport: (suspend (String, String, Boolean, Boolean) -> Unit)? = null,
    onAddGridWithTlsPin: (suspend (String, String, Boolean, Boolean, String?) -> Unit)? = null,
    onProbeCustomGrid: (suspend (String, Boolean, Boolean, String?) -> ProbedGridInfo)? = null,
    editingCustomGrid: Grid? = null,
    onDismissEditGrid: () -> Unit = {},
    onUpdateCustomGrid: (suspend (String, String, String, Boolean, Boolean) -> Unit)? = null,
    onRefreshCustomGrid: (suspend (String, String, String, Boolean, Boolean) -> Grid)? = null,
    pendingRemoveAccount: Pair<SavedAccountProfile, String>?,
    onConfirmRemoveAccount: (SavedAccountProfile) -> Unit,
    onDismissRemoveAccount: () -> Unit,
    pendingDeleteGrid: Grid?,
    customGrids: List<Grid>,
    savedAccounts: List<SavedAccountProfile>,
    onConfirmDeleteCustomGrid: (String) -> Unit,
    onDismissDeleteCustomGrid: () -> Unit,
    showJoinAccountSheet: Boolean = false,
    joinAccountGrid: Grid = Grid.AGNI,
    joinAccountRegisterUrl: String? = null,
    onDismissJoinAccountSheet: () -> Unit = {},
    onJoinAccountComplete: (username: String, password: String) -> Unit = { _, _ -> },
) {
    if (
        LoginCrashPromptLogic.shouldShowPostCrashPopup(
            pendingCrash = pendingCrash,
            isLoginWorking = working,
            isOverlayOpen = startupOverlay != StartupOverlay.NONE,
        )
    ) {
        CrashDetectedDialog(host = host, reportOverride = pendingCrash)
    }

    if (showAppearance) {
        AppearanceBottomSheet(host = host, onDismiss = onDismissAppearance)
    }

    if (showLanguagePicker) {
        LanguagePickerSheet(host = host, onDismiss = onDismissLanguagePicker)
    }

    if (showJoinAccountSheet && joinAccountRegisterUrl != null) {
        JoinAccountSheet(
            host = host,
            grid = joinAccountGrid,
            registerUrl = joinAccountRegisterUrl,
            onDismiss = onDismissJoinAccountSheet,
            onJoinComplete = onJoinAccountComplete,
        )
    }

    if (editingCustomGrid != null) {
        AddCustomGridDialog(
            editingGrid = editingCustomGrid,
            onDismiss = onDismissEditGrid,
            onAddGrid = onAddGrid,
            onSaveEditedGrid = onUpdateCustomGrid,
            onRefreshGridInfo = onRefreshCustomGrid,
        )
    } else if (showAddGridDialog) {
        AddCustomGridDialog(
            initialUri = scannedCustomGridUri,
            initialLabel = scannedCustomGridLabel,
            initialTlsFingerprintSha256 = scannedCustomGridTlsFingerprint,
            onApplyScannedInviteCode = onApplyScannedInviteCode,
            onDismiss = onDismissAddGrid,
            onAddGrid = onAddGrid,
            onAddGridWithTransport = onAddGridWithTransport,
            onAddGridWithTlsPin = onAddGridWithTlsPin,
            onProbeGridInfo = { rawUri, allowCleartextCaps, allowInsecureTls, tlsFingerprintSha256 ->
                val probe = onProbeCustomGrid
                if (probe != null) {
                    probe(rawUri, allowCleartextCaps, allowInsecureTls, tlsFingerprintSha256)
                } else {
                    host.probeCustomGridInfo(
                        rawUri = rawUri,
                        allowCleartextCaps = allowCleartextCaps,
                        allowInsecureTls = allowInsecureTls,
                        tlsFingerprintSha256 = tlsFingerprintSha256,
                    )
                }
            },
        )
    }

    pendingRemoveAccount?.let { (profile, gridLabel) ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSettingsR.string.social_confirm_remove_account_title),
            message = stringResource(FeatureSettingsR.string.social_confirm_remove_account_message, profile.residentName, gridLabel),
            confirmLabel = stringResource(FeatureSettingsR.string.social_confirm_remove_account_action),
            onConfirm = { onConfirmRemoveAccount(profile) },
            onDismiss = onDismissRemoveAccount,
            confirmTestTag = "login_remove_account_confirm",
            dismissTestTag = "login_remove_account_dismiss",
        )
    }

    pendingDeleteGrid?.let { targetGrid ->
        val affectedAccountCount = remember(targetGrid, customGrids, savedAccounts) {
            countAffectedSavedAccountsForCustomGrid(targetGrid, customGrids, savedAccounts)
        }
        val message = if (affectedAccountCount > 0) {
            viewerPluralStringResource(
                "shell_login_confirm_delete_grid_message_with_accounts",
                "Removes \"%1\$s\", %2\$d saved account, and its local data on this device, including saved credentials, chat logs, notecard drafts, lookbook entries, caches, and reminders.",
                "Removes \"%1\$s\", %2\$d saved accounts, and its local data on this device, including saved credentials, chat logs, notecard drafts, lookbook entries, caches, and reminders.",
                affectedAccountCount,
                targetGrid.label,
                affectedAccountCount,
            )
        } else {
            viewerStringResource(
                "shell_login_confirm_delete_grid_message_no_accounts",
                "Removes \"%1\$s\" and erases its local data on this device, including saved credentials, chat logs, notecard drafts, lookbook entries, caches, and reminders.",
                targetGrid.label,
            )
        }
        ConfirmDestructiveDialog(
            title = viewerStringResource("shell_login_confirm_delete_grid_title", "Delete Custom Grid?"),
            message = message,
            confirmLabel = stringResource(FeatureSettingsR.string.shell_login_confirm_delete_grid_action),
            onConfirm = { onConfirmDeleteCustomGrid(targetGrid.key) },
            onDismiss = onDismissDeleteCustomGrid,
            confirmTestTag = "login_delete_grid_confirm",
            dismissTestTag = "login_delete_grid_dismiss",
        )
    }
}

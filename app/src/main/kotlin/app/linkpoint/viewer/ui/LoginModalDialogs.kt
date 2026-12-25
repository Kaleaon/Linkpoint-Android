package app.linkpoint.viewer.ui

import androidx.compose.runtime.*
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog

@Composable
internal fun LoginModalDialogs(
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
        )
    }

    pendingRemoveAccount?.let { (profile, gridLabel) ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.social_confirm_remove_account_title),
            message = stringResource(
                R.string.social_confirm_remove_account_message,
                profile.residentName,
                gridLabel,
            ),
            confirmLabel = stringResource(R.string.social_confirm_remove_account_action),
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
            pluralStringResource(
                R.plurals.shell_login_confirm_delete_grid_message_with_accounts,
                affectedAccountCount,
                targetGrid.label,
                affectedAccountCount,
            )
        } else {
            stringResource(
                R.string.shell_login_confirm_delete_grid_message_no_accounts,
                targetGrid.label,
            )
        }
        ConfirmDestructiveDialog(
            title = stringResource(R.string.shell_login_confirm_delete_grid_title),
            message = message,
            confirmLabel = stringResource(R.string.shell_login_confirm_delete_grid_action),
            onConfirm = { onConfirmDeleteCustomGrid(targetGrid.key) },
            onDismiss = onDismissDeleteCustomGrid,
            confirmTestTag = "login_delete_grid_confirm",
            dismissTestTag = "login_delete_grid_dismiss",
        )
    }
}

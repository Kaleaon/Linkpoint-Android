package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.UserInfoError
import app.linkpoint.core.model.UserInfoState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun AccountPrivacySettingsPanel(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val userInfo by host.session.userInfo.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmationMessage by remember { mutableStateOf<String?>(null) }
    val syncedText = stringResource(FeatureSettingsR.string.settings_account_privacy_synced)

    AccountPrivacySettingsPanelContent(
        isConnected = isConnected,
        userInfo = userInfo,
        confirmationMessage = confirmationMessage,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        onToggleOnlyFriendsOnline = { checked ->
            confirmationMessage = null
            scope.launch {
                val _ = host.session.updateUserInfo(onlyFriendsOnline = checked).onSuccess {
                    confirmationMessage = syncedText
                }
            }
        },
        onToggleImViaEmail = { checked ->
            confirmationMessage = null
            scope.launch {
                val _ = host.session.updateUserInfo(imViaEmail = checked).onSuccess {
                    confirmationMessage = syncedText
                }
            }
        },
    )
}

@Composable
internal fun AccountPrivacySettingsPanelContent(
    isConnected: Boolean,
    userInfo: UserInfoState,
    confirmationMessage: String?,
    accentColor: Color,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    onToggleOnlyFriendsOnline: (Boolean) -> Unit,
    onToggleImViaEmail: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val subtitle = when {
        !isConnected -> stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_disconnected)

        !userInfo.loaded -> stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_loading)

        else -> {
            val visibilityLabel = if (userInfo.onlyFriendsOnline) {
                stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_friends_only)
            } else {
                stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_everyone)
            }
            val imEmailLabel = if (userInfo.imViaEmail) {
                stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_im_email_on)
            } else {
                stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_im_email_off)
            }
            "$visibilityLabel · $imEmailLabel"
        }
    }

    val controlsEnabled = isConnected && userInfo.loaded && !userInfo.updating
    val emailSummary = if (userInfo.email.isNotBlank()) {
        stringResource(
            FeatureSettingsR.string.settings_account_privacy_im_via_email_summary_with_email,
            userInfo.email,
        )
    } else {
        stringResource(FeatureSettingsR.string.settings_account_privacy_im_via_email_summary_no_email)
    }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_account_privacy_title),
        subtitle = subtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY),
    ) {
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_account_privacy_online_visibility_title),
            summary = stringResource(FeatureSettingsR.string.settings_account_privacy_online_visibility_summary),
            checked = userInfo.onlyFriendsOnline,
            enabled = controlsEnabled,
            onCheckedChange = onToggleOnlyFriendsOnline,
            modifier = Modifier.testTag("settings_account_privacy_online_visibility"),
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_account_privacy_im_via_email_title),
            summary = emailSummary,
            checked = userInfo.imViaEmail,
            enabled = controlsEnabled,
            onCheckedChange = onToggleImViaEmail,
            modifier = Modifier.testTag("settings_account_privacy_im_via_email"),
        )

        when {
            !isConnected -> {
                ThemedInlineStatusText(
                    text = stringResource(FeatureSettingsR.string.settings_account_privacy_notice_disconnected),
                    color = cs.onSurfaceVariant,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_account_privacy_notice"),
                )
            }

            userInfo.updating -> {
                ThemedInlineStatusText(
                    text = stringResource(FeatureSettingsR.string.settings_account_privacy_syncing),
                    color = cs.onSurfaceVariant,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_account_privacy_syncing"),
                )
            }

            userInfo.lastErrorReason != null -> {
                val errorDetail = userInfo.lastErrorReason?.formatLocalized().orEmpty()
                ThemedInlineStatusText(
                    text = stringResource(FeatureSettingsR.string.settings_account_privacy_sync_failed, errorDetail),
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("settings_account_privacy_error"),
                )
            }

            !confirmationMessage.isNullOrBlank() -> {
                ThemedInlineStatusText(
                    text = confirmationMessage,
                    color = cs.primary,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_account_privacy_confirmed"),
                )
            }

            userInfo.loaded && userInfo.lastConfirmedAtMs > 0L -> {
                ThemedInlineStatusText(
                    text = stringResource(FeatureSettingsR.string.settings_account_privacy_synced),
                    color = cs.primary,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_account_privacy_confirmed"),
                )
            }
        }
    }
}

@Composable
private fun UserInfoError.formatLocalized(): String = when (this) {
    UserInfoError.Disconnected ->
        stringResource(FeatureSettingsR.string.settings_account_privacy_error_disconnected)

    UserInfoError.Timeout ->
        stringResource(FeatureSettingsR.string.settings_account_privacy_error_timeout)

    UserInfoError.NetworkUnavailable ->
        viewerStringResource(
            "core_error_offline",
            "Unable to reach the server. Check your internet connection and try again.",
        )

    UserInfoError.UpdateFailed ->
        stringResource(FeatureSettingsR.string.settings_account_privacy_error_failed)
}

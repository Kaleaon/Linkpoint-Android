package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun SettingsChatCommandAndAutoReplaceSection(
    host: ViewerHost,
    buttonShape: androidx.compose.ui.graphics.Shape,
) {
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val chatAllowMuPose by host.chatAllowMuPose.collectAsStateWithLifecycle()
    val chatAutoCloseOoc by host.chatAutoCloseOoc.collectAsStateWithLifecycle()
    val chatAutoSplitLongMessages by host.chatAutoSplitLongMessages.collectAsStateWithLifecycle()
    val chatAutoReplaceEnabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val chatAutoReplaceLists by host.chatAutoReplaceLists.collectAsStateWithLifecycle()
    var showAutoReplaceManager by rememberSaveable { mutableStateOf(false) }

    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_bar_command_line_title),
        summary =
        stringResource(
            if (chatBarCommandLineEnabled) {
                FeatureSettingsR.string.settings_chat_bar_command_line_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_bar_command_line_summary_off
            },
        ),
        checked = chatBarCommandLineEnabled,
        onCheckedChange = { enabled -> host.setChatBarCommandLineEnabled(enabled) },
        modifier = Modifier.testTag("settings_chat_bar_command_line_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_allow_mu_pose_title),
        summary =
        stringResource(
            if (chatAllowMuPose) {
                FeatureSettingsR.string.settings_chat_allow_mu_pose_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_allow_mu_pose_summary_off
            },
        ),
        checked = chatAllowMuPose,
        onCheckedChange = { enabled -> host.setChatAllowMuPose(enabled) },
        modifier = Modifier.testTag("settings_chat_allow_mu_pose_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_auto_close_ooc_title),
        summary =
        stringResource(
            if (chatAutoCloseOoc) {
                FeatureSettingsR.string.settings_chat_auto_close_ooc_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_auto_close_ooc_summary_off
            },
        ),
        checked = chatAutoCloseOoc,
        onCheckedChange = { enabled -> host.setChatAutoCloseOoc(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_close_ooc_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_auto_split_long_messages_title),
        summary =
        stringResource(
            if (chatAutoSplitLongMessages) {
                FeatureSettingsR.string.settings_chat_auto_split_long_messages_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_auto_split_long_messages_summary_off
            },
        ),
        checked = chatAutoSplitLongMessages,
        onCheckedChange = { enabled -> host.setChatAutoSplitLongMessages(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_split_long_messages_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_auto_replace_title),
        summary =
        stringResource(
            if (chatAutoReplaceEnabled) {
                FeatureSettingsR.string.settings_chat_auto_replace_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_auto_replace_summary_off
            },
        ),
        checked = chatAutoReplaceEnabled,
        onCheckedChange = { enabled -> host.setChatAutoReplaceEnabled(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_replace_toggle"),
    )
    ThemedButton(
        onClick = { showAutoReplaceManager = true },
        shape = buttonShape,
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("settings_manage_auto_replace_lists"),
        variant = ThemedButtonVariant.TONAL,
    ) {
        Text(
            stringResource(FeatureSettingsR.string.settings_manage_auto_replace_lists_button, chatAutoReplaceLists.size),
        )
    }
    if (showAutoReplaceManager) {
        AutoReplaceSettingsDialogHost(
            host = host,
            onDismiss = { showAutoReplaceManager = false },
        )
    }
}

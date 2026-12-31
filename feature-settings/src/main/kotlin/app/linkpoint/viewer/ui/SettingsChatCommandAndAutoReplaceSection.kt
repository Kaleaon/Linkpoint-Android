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
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as SettingsR

@Composable
fun SettingsChatCommandAndAutoReplaceSection(
    host: ViewerHost,
    buttonShape: androidx.compose.ui.graphics.Shape,
) {
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val rezPlatformSizeMeters by host.rezPlatformSizeMeters.collectAsStateWithLifecycle()
    val chatAllowMuPose by host.chatAllowMuPose.collectAsStateWithLifecycle()
    val chatAutoCloseOoc by host.chatAutoCloseOoc.collectAsStateWithLifecycle()
    val chatAutoSplitLongMessages by host.chatAutoSplitLongMessages.collectAsStateWithLifecycle()
    val chatAutoReplaceEnabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val chatAutoReplaceLists by host.chatAutoReplaceLists.collectAsStateWithLifecycle()
    var showAutoReplaceManager by rememberSaveable { mutableStateOf(false) }

    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_bar_command_line_title", "Chat bar command line"),
        summary =
        stringResource(
            if (chatBarCommandLineEnabled) {
                SettingsR.string.settings_chat_bar_command_line_summary_on
            } else {
                SettingsR.string.settings_chat_bar_command_line_summary_off
            },
        ),
        checked = chatBarCommandLineEnabled,
        onCheckedChange = { enabled -> host.setChatBarCommandLineEnabled(enabled) },
        modifier = Modifier.testTag("settings_chat_bar_command_line_toggle"),
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_chat_rez_platform_size_title", "Default platform size"),
        summary = viewerStringResource("settings_chat_rez_platform_size_summary", "Default width in meters used by /rezplat and Build Studio"),
        value = rezPlatformSizeMeters,
        onValueChange = { meters ->
            host.setRezPlatformSizeMeters(meters.roundToInt().toFloat())
        },
        valueRange = Prefs.MIN_REZ_PLATFORM_SIZE_METERS..Prefs.MAX_REZ_PLATFORM_SIZE_METERS,
        steps = (Prefs.MAX_REZ_PLATFORM_SIZE_METERS - Prefs.MIN_REZ_PLATFORM_SIZE_METERS).toInt() - 1,
        unit = SliderValueUnit.METERS,
        valueFormatter = { meters -> "${meters.roundToInt()} m" },
        modifier = Modifier.testTag("settings_chat_rez_platform_size_row"),
        sliderModifier = Modifier.testTag("settings_chat_rez_platform_size_slider"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_allow_mu_pose_title", "Allow MU* poses"),
        summary =
        stringResource(
            if (chatAllowMuPose) {
                SettingsR.string.settings_chat_allow_mu_pose_summary_on
            } else {
                SettingsR.string.settings_chat_allow_mu_pose_summary_off
            },
        ),
        checked = chatAllowMuPose,
        onCheckedChange = { enabled -> host.setChatAllowMuPose(enabled) },
        modifier = Modifier.testTag("settings_chat_allow_mu_pose_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_auto_close_ooc_title", "Auto-close OOC delimiters"),
        summary =
        stringResource(
            if (chatAutoCloseOoc) {
                SettingsR.string.settings_chat_auto_close_ooc_summary_on
            } else {
                SettingsR.string.settings_chat_auto_close_ooc_summary_off
            },
        ),
        checked = chatAutoCloseOoc,
        onCheckedChange = { enabled -> host.setChatAutoCloseOoc(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_close_ooc_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_auto_split_long_messages_title", "Auto-split long messages"),
        summary =
        stringResource(
            if (chatAutoSplitLongMessages) {
                SettingsR.string.settings_chat_auto_split_long_messages_summary_on
            } else {
                SettingsR.string.settings_chat_auto_split_long_messages_summary_off
            },
        ),
        checked = chatAutoSplitLongMessages,
        onCheckedChange = { enabled -> host.setChatAutoSplitLongMessages(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_split_long_messages_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_auto_replace_title", "Auto-Replace chat keywords"),
        summary =
        stringResource(
            if (chatAutoReplaceEnabled) {
                SettingsR.string.settings_chat_auto_replace_summary_on
            } else {
                SettingsR.string.settings_chat_auto_replace_summary_off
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
            viewerStringResource(
                "settings_manage_auto_replace_lists_button",
                "Manage Auto-Replace Lists (%1\$d)",
                chatAutoReplaceLists.size,
            ),
        )
    }
    if (showAutoReplaceManager) {
        AutoReplaceSettingsDialogHost(
            host = host,
            onDismiss = { showAutoReplaceManager = false },
        )
    }
}
